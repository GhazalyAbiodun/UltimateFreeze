package io.github.ghazalyabiodun.ultimatefreeze.shizuku

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.view.inputmethod.InputMethodManager
import android.os.Looper
import android.os.Process as AndroidProcess
import androidx.annotation.Keep
import io.github.ghazalyabiodun.ultimatefreeze.BuildConfig
import io.github.ghazalyabiodun.ultimatefreeze.daemon.DaemonCommandResult
import io.github.ghazalyabiodun.ultimatefreeze.daemon.DaemonProtocol
import io.github.ghazalyabiodun.ultimatefreeze.daemon.PrivilegedDaemon
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Privileged Shizuku UserService.
 *
 * A single long-lived `/system/bin/sh` session is kept inside this service, so applying the
 * 3-layer stop engine does not fork a fresh shell for every command. The service is the only
 * component that talks to `am`, `cmd appops` and `pm`; nothing executes in the app's sandbox.
 */
@Keep
class UltimateFreezeUserService : IUltimateFreezeService.Stub {
    private val context: Context?
    private val shell = PrivilegedShell()
    private val snapshotWatchdog = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "ultimate-freeze-snapshot-watchdog").apply { isDaemon = true }
    }
    private val destroyed = AtomicBoolean(false)

    private val daemon: PrivilegedDaemon by lazy {
        PrivilegedDaemon(
            configFile = File(DaemonProtocol.CONFIG_PATH),
            pid = AndroidProcess.myPid(),
            exec = { command ->
                val result = run(command)
                DaemonCommandResult(result.exitCode, result.output)
            },
            activitiesOf = { pkg -> activityClasses(pkg) },
            canChangeComponents = { pkg -> canChangeComponents(pkg) },
            isSystemApp = { pkg -> isSystemPackage(pkg) },
            isInputMethod = { pkg -> isEnabledInputMethod(pkg) }
        ).also { it.start() }
    }

    @Keep
    constructor(providedContext: Context?) : super() {
        if (Looper.getMainLooper() == null) {
            Looper.prepareMainLooper()
        }
        context = resolveContext(providedContext)
        // Start the detached loopback IPC daemon eagerly so it is ready for the first sync.
        runCatching { daemon }
    }

    constructor() : this(null)

    override fun ping(): String = JSONObject()
        .put("ok", true)
        .put("uid", AndroidProcess.myUid())
        .put("pid", AndroidProcess.myPid())
        .toString()

    /**
     * Layer 1: `am force-stop`.
     * Layer 2: AppOps lockdown + restricted standby bucket (when [hardLock] is true).
     * Layer 3: component-level disabling of validated receivers/services only (never activities).
     *
     * Layer 1 runs first, then the other layers, then a final force-stop seals any wake-up race.
     */
    override fun applyLockdown(
        packageName: String?,
        components: Array<String>?,
        hardLock: Boolean,
        disableComponents: Boolean
    ): String {
        if (destroyed.get()) return errorJson("Service is shutting down")
        val pkg = packageName?.trim().orEmpty()
        if (!isValidPackage(pkg)) return errorJson("Invalid package name")

        val errors = JSONArray()
        val log = JSONArray()
        val disabled = JSONArray()

        // Layer 1 - immediate RAM reclamation.
        val firstStop = run("/system/bin/am force-stop ${sh(pkg)}")
        val firstStopOk = firstStop.succeeded()
        if (!firstStopOk) {
            errors.put("force-stop failed: ${firstStop.output.oneLineOrExit()}")
        } else {
            log.put("am force-stop $pkg")
        }

        // Layer 2 - system restriction lock.
        var restricted = false
        if (hardLock) {
            restricted = applySystemRestrictions(pkg, errors, log)
        }

        // Layer 3 - component-level wake-up disabling.
        if (disableComponents) {
            val safeComponents = filterSafeComponents(pkg, components, errors)
            if (safeComponents.isNotEmpty() && !canChangeComponents(pkg)) {
                // Android 10+ PackageManagerService rejects component state changes from the
                // shell UID unless the target package is testOnly (or the caller is root).
                // Report the platform limit plainly instead of spamming one stack trace per
                // component; layers 1-2 stay fully active.
                errors.put(LAYER3_SHELL_BLOCKED_MESSAGE)
            } else {
                for (component in safeComponents) {
                    val result = run("/system/bin/pm disable --user 0 ${sh(component)}")
                    if (result.succeeded()) {
                        disabled.put(component)
                        log.put("pm disable $component")
                    } else if (result.output.contains("Shell cannot change component state", ignoreCase = true)) {
                        errors.put(LAYER3_SHELL_BLOCKED_MESSAGE)
                        break
                    } else {
                        errors.put("disable $component failed: ${result.output.oneLineOrExit()}")
                    }
                }
            }
        }

        // Seal the lockdown: a broadcast/alarm that raced with layers 2-3 must not leave a
        // freshly started process behind. Preinstalled/system apps (default SMS/RCS, IMEs)
        // can be respawned by system bindings almost immediately, so check and re-stop them.
        var sealOk = true
        if (firstStopOk) {
            if (isSystemPackage(pkg)) {
                sealOk = forceStopSystemStabilized(pkg)
                if (sealOk) log.put("final force-stop $pkg (system immunity check)") else {
                    errors.put("final force-stop failed for system app $pkg")
                }
            } else {
                val seal = run("/system/bin/am force-stop ${sh(pkg)}")
                sealOk = seal.succeeded()
                if (!sealOk) errors.put("final force-stop failed: ${seal.output.oneLineOrExit()}")
            }
        }

        val forceStopped = firstStopOk && sealOk
        return JSONObject()
            .put("ok", forceStopped)
            .put("forceStopped", forceStopped)
            .put("restricted", restricted)
            .put("disabled", disabled)
            .put("errors", errors)
            .put("log", log)
            .toString()
    }

    /** Restores AppOps, standby bucket and every component recorded as disabled by this app. */
    override fun restoreApp(packageName: String?, disabledComponents: Array<String>?): String {
        if (destroyed.get()) return errorJson("Service is shutting down")
        val pkg = packageName?.trim().orEmpty()
        if (!isValidPackage(pkg)) return errorJson("Invalid package name")

        val errors = JSONArray()
        val log = JSONArray()
        val enabled = JSONArray()

        restoreSystemRestrictionsInternal(pkg, errors, log)

        var componentFailures = 0
        val safeComponents = filterSafeComponents(pkg, disabledComponents, errors)
        for (component in safeComponents) {
            val result = run("/system/bin/pm enable --user 0 ${sh(component)}")
            if (result.succeeded()) {
                enabled.put(component)
                log.put("pm enable $component")
            } else {
                componentFailures++
                errors.put("enable $component failed: ${result.output.oneLineOrExit()}")
            }
        }

        return JSONObject()
            .put("ok", errors.length() == 0)
            .put("enabled", enabled)
            .put("errors", errors)
            .put("log", log)
            .toString()
    }

    /** Re-enables tracked components while an app is open (open-window component mode). */
    override fun enableComponents(packageName: String?, components: Array<String>?): String {
        if (destroyed.get()) return errorJson("Service is shutting down")
        val pkg = packageName?.trim().orEmpty()
        if (!isValidPackage(pkg)) return errorJson("Invalid package name")

        val errors = JSONArray()
        val log = JSONArray()
        val enabled = JSONArray()

        val safeComponents = filterSafeComponents(pkg, components, errors)
        for (component in safeComponents) {
            val result = run("/system/bin/pm enable --user 0 ${sh(component)}")
            if (result.succeeded()) {
                enabled.put(component)
                log.put("pm enable $component")
            } else {
                errors.put("enable $component failed: ${result.output.oneLineOrExit()}")
            }
        }

        return JSONObject()
            .put("ok", errors.length() == 0)
            .put("enabled", enabled)
            .put("errors", errors)
            .put("log", log)
            .toString()
    }

    /** Removes only the AppOps lock and standby bucket restriction, keeping components disabled. */
    override fun restoreSystemRestrictions(packageName: String?): String {
        if (destroyed.get()) return errorJson("Service is shutting down")
        val pkg = packageName?.trim().orEmpty()
        if (!isValidPackage(pkg)) return errorJson("Invalid package name")

        val errors = JSONArray()
        val log = JSONArray()
        restoreSystemRestrictionsInternal(pkg, errors, log)
        return JSONObject()
            .put("ok", errors.length() == 0)
            .put("errors", errors)
            .put("log", log)
            .toString()
    }

    /** Exempts Ultimate Freeze itself from battery/background restrictions (self-protection). */
    override fun applySelfProtection(packageName: String?): String {
        if (destroyed.get()) return errorJson("Service is shutting down")
        val pkg = packageName?.trim().orEmpty()
        if (!PrivilegedCommandPolicy.isValidPackage(pkg) || pkg != BuildConfig.APPLICATION_ID) {
            return errorJson("Self-protection is restricted to Ultimate Freeze itself")
        }
        val errors = JSONArray()
        val log = JSONArray()
        // Device-idle whitelisting makes Android report the EXEMPTED standby bucket (5);
        // `am set-standby-bucket` accepts active/working_set/frequent/rare/restricted/never
        // only, so use active as the explicit bucket fallback.
        val commands = listOf(
            "dumpsys deviceidle whitelist +$pkg",
            "am set-standby-bucket $pkg active",
            "cmd appops set $pkg RUN_IN_BACKGROUND allow",
            "cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow"
        )
        for (command in commands) {
            val result = run("/system/bin/$command")
            if (result.succeeded()) {
                log.put(command)
            } else {
                errors.put("$command failed: ${result.output.oneLineOrExit()}")
            }
        }
        return JSONObject()
            .put("ok", errors.length() == 0)
            .put("errors", errors)
            .put("log", log)
            .toString()
    }

    /** Returns loopback IPC endpoint + daemon health. */
    override fun daemonInfo(): String = runCatching { daemon.infoJson() }.getOrElse { error ->
        errorJson("Daemon unavailable: ${error.message ?: error.javaClass.simpleName}")
    }

    /**
     * Returns a compact raw report for the memory / running-services dashboard. Each probe is
     * bounded with `timeout` so the combined command stays inside the persistent shell's 20 s
     * watchdog even on a heavily loaded device.
     */
    override fun systemSnapshot(): String {
        if (destroyed.get()) return errorJson("Service is shutting down")
        val result = captureSystemSnapshot()
        val raw = result.output
        if (!raw.contains("__UF_MEMINFO__") || !raw.contains("__UF_MEM__")) {
            return errorJson("Memory stats unavailable: ${raw.oneLineOrExit()}")
        }
        return JSONObject()
            .put("ok", true)
            .put("raw", raw)
            .toString()
    }

    /**
     * Runs the read-only dashboard probes in their own short-lived shell so a slow `dumpsys`
     * never sits in front of a lockdown command queued on the persistent privileged shell.
     */
    @Synchronized
    private fun captureSystemSnapshot(): ShellResult {
        val process = try {
            ProcessBuilder("/system/bin/sh", "-c", SNAPSHOT_COMMAND)
                .redirectErrorStream(true)
                .start()
        } catch (error: Exception) {
            return ShellResult(-1, "could not start snapshot shell: ${error.message ?: error.javaClass.simpleName}")
        }
        val watchdog = snapshotWatchdog.schedule(
            { runCatching { process.destroyForcibly() } },
            SNAPSHOT_TIMEOUT_SECONDS,
            TimeUnit.SECONDS
        )
        return try {
            val output = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val exitCode = process.waitFor()
            ShellResult(exitCode, output.trim())
        } catch (error: Exception) {
            ShellResult(-1, "snapshot failed: ${error.message ?: error.javaClass.simpleName}")
        } finally {
            watchdog.cancel(false)
            runCatching { process.destroy() }
        }
    }

    override fun destroy() {
        if (!destroyed.compareAndSet(false, true)) return
        runCatching { snapshotWatchdog.shutdownNow() }
        runCatching { daemon.stop() }
        runCatching { shell.close() }
        exitProcess(0)
    }

    private fun applySystemRestrictions(pkg: String, errors: JSONArray, log: JSONArray): Boolean {
        var allOk = true
        for (op in RESTRICTED_OPS) {
            val result = run("/system/bin/cmd appops set ${sh(pkg)} $op ignore")
            if (result.succeeded()) {
                log.put("appops $op=ignore")
            } else {
                allOk = false
                errors.put("appops $op failed: ${result.output.oneLineOrExit()}")
            }
        }
        val bucket = run("/system/bin/am set-standby-bucket ${sh(pkg)} restricted")
        if (bucket.succeeded()) {
            log.put("standby-bucket=restricted")
        } else {
            allOk = false
            errors.put("standby bucket failed: ${bucket.output.oneLineOrExit()}")
        }
        return allOk
    }

    private fun restoreSystemRestrictionsInternal(pkg: String, errors: JSONArray, log: JSONArray) {
        for (op in RESTRICTED_OPS) {
            val result = run("/system/bin/cmd appops set ${sh(pkg)} $op allow")
            if (result.succeeded()) {
                log.put("appops $op=allow")
            } else {
                errors.put("restore appops $op failed: ${result.output.oneLineOrExit()}")
            }
        }
        val bucket = run("/system/bin/am set-standby-bucket ${sh(pkg)} active")
        if (bucket.succeeded()) {
            log.put("standby-bucket=active")
        } else {
            errors.put("restore standby bucket failed: ${bucket.output.oneLineOrExit()}")
        }
    }

    /**
     * Validates every requested component. Only `pkg/class` entries whose class belongs to
     * receivers/services are accepted. Any class that is also a declared Activity is refused,
     * giving a second, privileged line of defence behind the client-side scanner.
     */
    private fun filterSafeComponents(pkg: String, components: Array<String>?, errors: JSONArray): List<String> {
        val requested = components.orEmpty()
            .mapNotNull { it?.trim() }
            .filter { it.isNotEmpty() }
        if (requested.isEmpty()) return emptyList()

        // Fail closed: without a PackageManager we cannot prove a component is not an Activity.
        val activities = activityClasses(pkg)
        if (activities == null) {
            errors.put("refused components: PackageManager unavailable to verify Activity safety")
            return emptyList()
        }
        val accepted = LinkedHashSet<String>()
        requested.forEach { component ->
            if (!isValidComponent(pkg, component)) {
                errors.put("refused invalid component: $component")
                return@forEach
            }
            val className = component.substringAfter('/')
            if (className in activities) {
                errors.put("refused Activity component: $component")
                return@forEach
            }
            accepted.add(component)
        }
        return accepted.toList()
    }

    /** Returns declared Activity class names, or null when the target package cannot be inspected. */
    private fun activityClasses(pkg: String): Set<String>? {
        val manager = context?.packageManager ?: return null
        return runCatching {
            @Suppress("DEPRECATION")
            val info = manager.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES)
            info.activities.orEmpty().mapNotNull { it.name }.toSet()
        }.getOrNull()
    }

    /** Preinstalled / updated system apps can be respawned by Android after force-stop. */
    private fun isSystemPackage(pkg: String): Boolean {
        val manager = context?.packageManager ?: return false
        return runCatching {
            @Suppress("DEPRECATION")
            val info = manager.getApplicationInfo(pkg, 0)
            (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
        }.getOrDefault(false)
    }

    private fun isEnabledInputMethod(pkg: String): Boolean {
        val manager = context ?: return false
        return runCatching {
            val imm = manager.getSystemService(InputMethodManager::class.java)
            imm?.enabledInputMethodList?.any { it.packageName == pkg } == true
        }.getOrDefault(false)
    }

    private fun isPackageProcessRunning(pkg: String): Boolean {
        val result = run("/system/bin/ps -A -o NAME")
        if (result.exitCode != 0) return false
        return result.output.lineSequence().any { raw ->
            val name = raw.trim()
            name == pkg || name.startsWith("$pkg:")
        }
    }

    /**
     * Repeats force-stop for system packages that Android immediately respawns through system
     * bindings (default SMS/RCS service, provider access, input method). Stops as soon as the
     * package stays dead; capped at three attempts so the binder call never blocks for long.
     */
    private fun forceStopSystemStabilized(pkg: String): Boolean {
        var ok = true
        repeat(SYSTEM_STOP_ATTEMPTS) { attempt ->
            val result = run("/system/bin/am force-stop ${sh(pkg)}")
            if (attempt == 0 && !result.succeeded()) ok = false
            if (attempt == SYSTEM_STOP_ATTEMPTS - 1) return ok
            runCatching { Thread.sleep(SYSTEM_STOP_DELAY_MS) }
            if (!isPackageProcessRunning(pkg)) return ok
        }
        return ok
    }

    /**
     * True when the privileged shell is allowed to change component state for [pkg]: root-mode
     * Shizuku can always do it; the shell UID can only do it for testOnly packages on Android 10+.
     * If PackageManager is unavailable we return true and let the command itself decide.
     */
    private fun canChangeComponents(pkg: String): Boolean {
        if (AndroidProcess.myUid() == 0) return true
        val manager = context?.packageManager ?: return true
        return runCatching {
            @Suppress("DEPRECATION")
            val info = manager.getApplicationInfo(pkg, 0)
            (info.flags and ApplicationInfo.FLAG_TEST_ONLY) != 0
        }.getOrDefault(true)
    }

    private fun run(command: String): ShellResult {
        if (destroyed.get()) return ShellResult(-1, "service destroyed")
        return shell.run(command)
    }

    private class PrivilegedShell {
        private var process: Process? = null
        private var reader: BufferedReader? = null
        private var writer: BufferedWriter? = null
        private var counter = 0
        private val watchdog = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "ultimate-freeze-shell-watchdog").apply { isDaemon = true }
        }

        @Synchronized
        fun run(command: String): ShellResult {
            var lastError = "shell did not start"
            repeat(2) { attempt ->
                try {
                    ensureStarted()
                    val marker = "__UF_DONE_${counter++}_${System.nanoTime()}__"
                    val outputWriter = writer ?: throw IOException("Shell writer unavailable")
                    outputWriter.write(command)
                    outputWriter.newLine()
                    outputWriter.write("printf '\\n$marker:%s\\n' \"\$?\"")
                    outputWriter.newLine()
                    outputWriter.flush()

                    val timeout = watchdog.schedule(
                        { runCatching { process?.destroy() } },
                        COMMAND_TIMEOUT_SECONDS,
                        TimeUnit.SECONDS
                    )
                    try {
                        val output = StringBuilder()
                        val input = reader ?: throw IOException("Shell reader unavailable")
                        while (true) {
                            val line = input.readLine() ?: throw IOException("Privileged shell closed")
                            val markerIndex = line.lastIndexOf("$marker:")
                            if (markerIndex >= 0) {
                                val prefix = line.substring(0, markerIndex)
                                if (prefix.isNotEmpty()) output.append(prefix).append('\n')
                                val exitCode = line.substring(markerIndex + marker.length + 1)
                                    .trim()
                                    .toIntOrNull()
                                    ?: -1
                                return ShellResult(exitCode, output.toString().trim())
                            }
                            output.append(line).append('\n')
                        }
                    } finally {
                        timeout.cancel(false)
                    }
                } catch (error: Exception) {
                    lastError = error.message ?: error.javaClass.simpleName
                    reset()
                    if (attempt == 0) {
                        // One transparent retry after restarting a dead or timed-out shell.
                    }
                }
            }
            return ShellResult(-1, "privileged shell error: $lastError")
        }

        private fun ensureStarted() {
            val current = process
            if (current != null && current.isAlive && reader != null && writer != null) return
            reset()
            val started = ProcessBuilder("/system/bin/sh")
                .redirectErrorStream(true)
                .start()
            process = started
            reader = BufferedReader(InputStreamReader(started.inputStream, Charsets.UTF_8))
            writer = BufferedWriter(OutputStreamWriter(started.outputStream, Charsets.UTF_8))
        }

        private fun reset() {
            runCatching { writer?.close() }
            runCatching { reader?.close() }
            runCatching { process?.destroy() }
            writer = null
            reader = null
            process = null
        }

        @Synchronized
        fun close() {
            reset()
            watchdog.shutdownNow()
        }
    }

    private data class ShellResult(val exitCode: Int, val output: String) {
        /**
         * `am` and `pm` occasionally print an error while still returning exit code 0, so both
         * the exit status and known error markers are checked.
         */
        fun succeeded(): Boolean {
            if (exitCode != 0) return false
            val text = output.lowercase()
            return FAILURE_MARKERS.none { marker -> marker in text }
        }
    }

    private companion object {
        val RESTRICTED_OPS = listOf(
            "RUN_IN_BACKGROUND",
            "RUN_ANY_IN_BACKGROUND",
            "WAKE_LOCK",
            "START_FOREGROUND"
        )

        val FAILURE_MARKERS = listOf(
            "error:",
            "exception",
            "permission denial",
            "bad argument",
            "illegalargument",
            "unknown component",
            "unknown operation",
            "unknown package",
            "usage:"
        )

        const val COMMAND_TIMEOUT_SECONDS = 20L
        const val SNAPSHOT_TIMEOUT_SECONDS = 18L
        const val SYSTEM_STOP_ATTEMPTS = 3
        const val SYSTEM_STOP_DELAY_MS = 800L

        const val SNAPSHOT_COMMAND =
            "echo __UF_MEMINFO__; " +
                "grep -E '^(MemTotal|MemFree|MemAvailable|SwapTotal|SwapFree):' /proc/meminfo; " +
                "echo __UF_SERVICES__; " +
                "timeout 4 dumpsys activity services 2>/dev/null | grep -E '^[[:space:]]*\\*[[:space:]]+(Restarting[[:space:]]+)?ServiceRecord|^[[:space:]]+(packageName|processName|isForeground)='; " +
                "echo __UF_MEM__; " +
                "timeout 8 dumpsys meminfo -c 2>/dev/null | grep -E '^(proc,|oom,|ram,|zram,|tuning,)'; " +
                "echo __UF_OOM__; " +
                "timeout 4 dumpsys activity oom 2>/dev/null | grep -E '^[[:space:]]+OOM levels:|^[[:space:]]+-?[0-9]+:|^[[:space:]]+(PERS|Proc) #|^[[:space:]]+(oom:|state:|cached=)'"

        const val LAYER3_SHELL_BLOCKED_MESSAGE =
            "Layer 3 unavailable: Android blocks component changes from the non-root Shizuku shell " +
                "for regular apps. Layers 1-2 remain active; run Shizuku as root to disable wake components."

        fun isValidPackage(pkg: String): Boolean = PrivilegedCommandPolicy.isValidPackage(pkg)

        fun isValidComponent(pkg: String, component: String): Boolean =
            PrivilegedCommandPolicy.isValidComponent(pkg, component)

        fun sh(value: String): String = PrivilegedCommandPolicy.quote(value)

        fun String.oneLineOrExit(): String = trim().lineSequence().firstOrNull()?.take(180)
            ?.takeIf { it.isNotBlank() } ?: "non-zero exit"

        fun errorJson(message: String): String = JSONObject()
            .put("ok", false)
            .put("forceStopped", false)
            .put("restricted", false)
            .put("disabled", JSONArray())
            .put("errors", JSONArray().put(message))
            .toString()

        fun resolveContext(provided: Context?): Context? {
            val base = provided ?: runCatching {
                val activityThread = Class.forName("android.app.ActivityThread")
                val systemMain = activityThread.getMethod("systemMain").invoke(null)
                activityThread.getMethod("getSystemContext").invoke(systemMain) as? Context
            }.getOrNull()
            if (base != null && AndroidProcess.myUid() == AndroidProcess.SHELL_UID && base.packageName != "com.android.shell") {
                return runCatching {
                    base.createPackageContext("com.android.shell", Context.CONTEXT_IGNORE_SECURITY)
                }.getOrDefault(base)
            }
            return base
        }
    }
}
