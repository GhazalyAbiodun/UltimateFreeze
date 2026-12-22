package io.github.ghazalyabiodun.ultimatefreeze.daemon

import io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppConfig
import io.github.ghazalyabiodun.ultimatefreeze.shizuku.PrivilegedCommandPolicy
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

data class DaemonCommandResult(val exitCode: Int, val output: String) {
    fun succeeded(): Boolean {
        if (exitCode != 0) return false
        val text = output.lowercase()
        return FAILURE_MARKERS.none { marker -> marker in text }
    }

    private companion object {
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
    }
}

/**
 * Detached privileged daemon running inside the Shizuku UserService process.
 *
 * - Binds an authenticated loopback TCP server for config + foreground sync from the app.
 * - Persists the synced snapshot to [configFile] and reads that JSON file directly from disk.
 * - While the app IPC client is connected, the app's accessibility service + coordinator handle
 *   event-driven exits (the daemon keeps shadow deadlines ready for failover).
 * - If the app process is killed (IPC socket closes), a low-frequency fallback watcher (1.5 s)
 *   takes over using the on-disk config, so enabled apps are still locked until the next reboot.
 *
 * This class intentionally uses only JDK + org.json classes so the privileged process never
 * loads Compose, Room, DataStore or AndroidX UI code.
 */
class PrivilegedDaemon(
    private val configFile: File,
    private val pid: Int,
    private val exec: (String) -> DaemonCommandResult,
    private val activitiesOf: (String) -> Set<String>?,
    private val canChangeComponents: (String) -> Boolean,
    private val isSystemApp: (String) -> Boolean = { false },
    private val isInputMethod: (String) -> Boolean = { false }
) {
    private val token = UUID.randomUUID().toString()
    private val snapshotLock = Any()
    private val fileLock = Any()
    private val clientLock = Any()
    private val deadlines = ConcurrentHashMap<String, Long>()
    private val openSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val clients = AtomicInteger(0)

    @Volatile
    private var running = false

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var snapshot = DaemonSnapshot(emptyMap(), emptySet())

    @Volatile
    private var lastForeground: String? = null

    @Volatile
    private var lastLoadedModified = -1L

    @Volatile
    private var watcher: Thread? = null

    @Volatile
    private var systemVerifier: Thread? = null

    fun start() {
        if (running) return
        running = true
        loadFromDisk(force = true)
        val socket = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 8)
            }
        }.getOrNull()
        serverSocket = socket
        if (socket != null) {
            thread(start = true, isDaemon = true, name = "ultimate-freeze-daemon-ipc") {
                acceptLoop(socket)
            }
        }
        startSystemVerifier()
    }

    fun stop() {
        running = false
        runCatching { serverSocket?.close() }
        serverSocket = null
        openSockets.forEach { socket -> runCatching { socket.close() } }
        openSockets.clear()
        stopWatcher()
        systemVerifier?.interrupt()
        systemVerifier = null
    }

    fun infoJson(): String {
        val current = currentSnapshot()
        return JSONObject()
            .put("ok", true)
            .put("running", running)
            .put("port", serverSocket?.localPort ?: -1)
            .put("token", token)
            .put("pid", pid)
            .put("configPath", configFile.absolutePath)
            .put("clients", clients.get())
            .put("enabledApps", current.configs.values.count { it.enabled })
            .put("watching", watcher?.isAlive == true)
            .toString()
    }

    // ---------------------------------------------------------------------------------------------
    // Loopback IPC server
    // ---------------------------------------------------------------------------------------------

    private fun acceptLoop(server: ServerSocket) {
        while (running) {
            val client = try {
                server.accept()
            } catch (_: Exception) {
                if (!running) break else continue
            }
            openSockets += client
            thread(start = true, isDaemon = true, name = "ultimate-freeze-daemon-client") {
                handleClient(client)
            }
        }
    }

    private fun handleClient(socket: Socket) {
        var authed = false
        var writer: BufferedWriter? = null
        try {
            socket.tcpNoDelay = true
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val out = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
            writer = out

            val authLine = reader.readLine() ?: return
            val auth = runCatching { JSONObject(authLine) }.getOrNull() ?: return
            if (auth.optString("type") != DaemonProtocol.TYPE_AUTH || auth.optString("token") != token) {
                return
            }

            authed = true
            clients.incrementAndGet()
            stopWatcher()
            reply(out, JSONObject().put("ok", true).put("clients", clients.get()))

            while (running) {
                val line = reader.readLine() ?: break
                val request = runCatching { JSONObject(line) }.getOrNull() ?: continue
                when (request.optString("type")) {
                    DaemonProtocol.TYPE_SYNC -> {
                        val incoming = DaemonProtocol.parseSnapshot(request)
                        setSnapshot(incoming)
                        saveToDisk(incoming)
                        reply(out, JSONObject().put("ok", true).put("clients", clients.get()))
                    }
                    DaemonProtocol.TYPE_FOREGROUND -> {
                        handleForegroundMessage(request.optString("package"))
                        reply(out, JSONObject().put("ok", true))
                    }
                    DaemonProtocol.TYPE_PING -> reply(out, JSONObject(infoJson()))
                    else -> reply(out, JSONObject().put("ok", false).put("error", "unknown type"))
                }
            }
        } catch (_: Exception) {
            // Socket closed / broken pipe: fall through to cleanup and failover watcher.
        } finally {
            if (authed && clients.decrementAndGet() <= 0) {
                clients.set(0)
                ensureWatcher()
            }
            runCatching { writer?.flush() }
            runCatching { writer?.close() }
            runCatching { socket.close() }
            openSockets -= socket
        }
    }

    private fun reply(writer: BufferedWriter, json: JSONObject) {
        synchronized(writer) {
            writer.write(json.toString())
            writer.newLine()
            writer.flush()
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Foreground shadow tracking + failover watcher
    // ---------------------------------------------------------------------------------------------

    private fun handleForegroundMessage(packageName: String) {
        val pkg = packageName.trim()
        if (!isValidForegroundPackage(pkg) || isTransientPackage(pkg)) return
        synchronized(snapshotLock) {
            val previous = lastForeground
            if (pkg == previous) return
            lastForeground = pkg
            val configs = snapshot.configs
            if (previous != null && previous != pkg) {
                val previousConfig = configs[previous]
                if (previousConfig?.enabled == true) scheduleDeadline(previousConfig)
            }
            if (configs[pkg]?.enabled == true) {
                deadlines.remove(pkg)
            }
        }
    }

    private fun scheduleDeadline(config: ManagedAppConfig) {
        val waitMs = maxOf(config.gracePeriodSeconds.coerceAtLeast(0) * 1_000L, MIN_DEBOUNCE_MS)
        deadlines[config.packageName] = System.currentTimeMillis() + waitMs
    }

    private fun ensureWatcher() {
        if (!running || clients.get() > 0) return
        if (watcher?.isAlive == true) return
        val hasEnabled = currentSnapshot().configs.values.any { it.enabled }
        if (!hasEnabled) return
        watcher = thread(start = true, isDaemon = true, name = "ultimate-freeze-daemon-watcher") {
            watcherLoop()
        }
    }

    private fun stopWatcher() {
        watcher?.interrupt()
        watcher = null
    }

    // ---------------------------------------------------------------------------------------------
    // Respawn verifier (all managed apps, including system apps / keyboards)
    // ---------------------------------------------------------------------------------------------

    /**
     * Some packages are restarted by Android bindings even after `am force-stop`: preinstalled
     * SMS/RCS apps, IMEs, providers, or any app with system-bound services. Every few seconds
     * inspect all enabled managed packages; if one is running in the background (not the
     * visible app, not inside its exit grace period, and not a keyboard currently on screen),
     * force-stop it again. Nothing is done when no managed package is running.
     */
    private fun startSystemVerifier() {
        if (systemVerifier?.isAlive == true) return
        systemVerifier = thread(start = true, isDaemon = true, name = "ultimate-freeze-daemon-respawn-verifier") {
            systemVerifierLoop()
        }
    }

    private fun systemVerifierLoop() {
        try {
            while (running) {
                Thread.sleep(SYSTEM_VERIFY_INTERVAL_MS)
                if (!running) break
                verifyRunningManagedApps()
            }
        } catch (_: InterruptedException) {
            // Stopping.
        } finally {
            systemVerifier = null
        }
    }

    private fun verifyRunningManagedApps() {
        val configs = currentSnapshot().configs.values.filter { it.enabled }
        if (configs.isEmpty()) return
        val running = runningProcessNames()
        if (running.isEmpty()) return
        val actualForeground = detectForegroundPackage()
        val imeShown = isInputMethodShown()
        val activeIme = if (imeShown) currentInputMethodPackage() else null
        val now = System.currentTimeMillis()
        for (config in configs) {
            val pkg = config.packageName
            if (!isProcessRunning(pkg, running)) continue
            if (actualForeground != null) {
                if (pkg == actualForeground) continue
            } else if (pkg == lastForeground) {
                continue
            }
            val deadline = deadlines[pkg]
            if (deadline != null) {
                if (now < deadline) continue
                deadlines.remove(pkg, deadline)
            }
            if (imeShown && (pkg == activeIme || isInputMethod(pkg))) continue
            forceStopStabilized(pkg)
        }
    }

    private fun isInputMethodShown(): Boolean {
        val result = exec(
            "/system/bin/dumpsys input_method | /system/bin/grep -m 1 'mInputShown=true'"
        )
        return result.exitCode == 0 && result.output.contains("mInputShown=true")
    }

    private fun currentInputMethodPackage(): String? {
        val result = exec(
            "/system/bin/dumpsys input_method | /system/bin/grep -m 1 'mCurMethodId='"
        )
        if (result.exitCode != 0) return null
        val value = result.output.substringAfter("mCurMethodId=", "").trim().substringBefore(' ')
        val pkg = value.substringBefore('/').trim()
        return pkg.takeIf { it.isNotEmpty() }
    }

    private fun runningProcessNames(): List<String> {
        val result = exec("/system/bin/ps -A -o NAME")
        if (result.exitCode != 0) return emptyList()
        return result.output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    }

    private fun isProcessRunning(pkg: String, names: List<String>): Boolean =
        names.any { it == pkg || it.startsWith("$pkg:") }

    private fun isPackageProcessRunning(pkg: String): Boolean =
        isProcessRunning(pkg, runningProcessNames())

    private fun forceStopStabilized(pkg: String) {
        repeat(SYSTEM_STOP_ATTEMPTS) { attempt ->
            exec("/system/bin/am force-stop ${q(pkg)}")
            if (attempt == SYSTEM_STOP_ATTEMPTS - 1) return
            runCatching { Thread.sleep(SYSTEM_STOP_DELAY_MS) }
            if (!isPackageProcessRunning(pkg)) return
        }
    }

    private fun watcherLoop() {
        try {
            processPendingRestores()
            while (running && clients.get() == 0) {
                reloadIfChanged()
                if (currentSnapshot().configs.values.none { it.enabled }) break
                val actual = detectForegroundPackage()
                if (actual != null) handleWatcherForeground(actual)
                enforceDueDeadlines()
                try {
                    Thread.sleep(WATCH_INTERVAL_MS)
                } catch (_: InterruptedException) {
                    break
                }
            }
        } finally {
            watcher = null
        }
    }

    private fun handleWatcherForeground(packageName: String) {
        if (!isValidForegroundPackage(packageName) || isTransientPackage(packageName)) return
        synchronized(snapshotLock) {
            val previous = lastForeground
            if (packageName == previous) return
            lastForeground = packageName
            val configs = snapshot.configs
            if (previous != null) {
                val previousConfig = configs[previous]
                if (previousConfig?.enabled == true) scheduleDeadline(previousConfig)
            }
            val entered = configs[packageName]
            if (entered?.enabled == true) {
                deadlines.remove(packageName)
                enableComponentsForEnter(entered)
            }
        }
    }

    private fun enforceDueDeadlines() {
        val now = System.currentTimeMillis()
        val current = currentSnapshot()
        for ((packageName, deadline) in deadlines.entries.toList()) {
            if (now < deadline) continue
            if (!deadlines.remove(packageName, deadline)) continue
            if (lastForeground == packageName) continue
            val config = current.configs[packageName] ?: continue
            if (!config.enabled) continue
            val updated = lockdownInternal(config)
            updateSnapshotConfig(updated)
        }
    }

    private fun processPendingRestores() {
        val current = currentSnapshot()
        if (current.pendingRestores.isEmpty()) return
        val configs = current.configs.toMutableMap()
        val pending = current.pendingRestores.toMutableSet()
        for (packageName in current.pendingRestores.toList()) {
            val config = configs[packageName]
            if (config == null) {
                pending.remove(packageName)
                continue
            }
            restoreInternal(packageName, config)
            pending.remove(packageName)
            if (!config.enabled) configs.remove(packageName)
        }
        val updated = DaemonSnapshot(configs, pending)
        setSnapshot(updated)
        saveToDisk(updated)
    }

    private fun detectForegroundPackage(): String? {
        val result = exec(
            "/system/bin/dumpsys activity activities | /system/bin/grep -m 1 -E " +
                "'topResumedActivity=|ResumedActivity:'"
        )
        if (result.exitCode != 0 || result.output.isBlank()) return null
        return FOREGROUND_REGEX.find(result.output)?.groupValues?.getOrNull(1)
    }

    // ---------------------------------------------------------------------------------------------
    // Privileged operations
    // ---------------------------------------------------------------------------------------------

    private fun lockdownInternal(config: ManagedAppConfig): ManagedAppConfig {
        val pkg = config.packageName
        if (!PrivilegedCommandPolicy.isValidPackage(pkg)) return config

        exec("/system/bin/am force-stop ${q(pkg)}")
        if (config.hardLockBackground) {
            RESTRICTED_OPS.forEach { op ->
                exec("/system/bin/cmd appops set ${q(pkg)} $op ignore")
            }
            exec("/system/bin/am set-standby-bucket ${q(pkg)} restricted")
        }

        var disabled: Set<String> = config.disabledComponents
        var wakeComponents = config.wakeComponents
        if (config.disableWakeComponents) {
            val candidates = LinkedHashSet<String>()
            candidates += config.wakeComponents
            candidates += config.disabledComponents
            val safe = safeComponents(pkg, candidates)
            wakeComponents = config.wakeComponents + safe
            if (safe.isNotEmpty() && canChangeComponents(pkg)) {
                val newlyDisabled = LinkedHashSet<String>()
                for (component in safe) {
                    val result = exec("/system/bin/pm disable --user 0 ${q(component)}")
                    if (result.succeeded()) {
                        newlyDisabled += component
                    } else if (result.output.contains("Shell cannot change component state", ignoreCase = true)) {
                        newlyDisabled.clear()
                        break
                    }
                }
                disabled = newlyDisabled
            } else if (safe.isNotEmpty()) {
                disabled = emptySet()
            }
        }

        if (isSystemApp(pkg)) {
            forceStopStabilized(pkg)
        } else {
            exec("/system/bin/am force-stop ${q(pkg)}")
        }
        return config.copy(
            disabledComponents = if (config.disableWakeComponents) disabled else config.disabledComponents,
            wakeComponents = if (config.disableWakeComponents) wakeComponents else emptySet()
        )
    }

    private fun enableComponentsForEnter(config: ManagedAppConfig) {
        val shouldEnable = !config.disableWakeComponents || config.keepComponentsDisabledWhileClosedOnly
        if (!shouldEnable || config.disabledComponents.isEmpty()) return
        val pkg = config.packageName
        val safe = safeComponents(pkg, config.disabledComponents)
        if (safe.isEmpty()) return
        val enabled = LinkedHashSet<String>()
        for (component in safe) {
            if (exec("/system/bin/pm enable --user 0 ${q(component)}").succeeded()) {
                enabled += component
            }
        }
        if (enabled.isNotEmpty()) {
            val updated = config.copy(disabledComponents = config.disabledComponents - enabled)
            updateSnapshotConfig(updated)
        }
    }

    private fun restoreInternal(packageName: String, config: ManagedAppConfig) {
        if (!PrivilegedCommandPolicy.isValidPackage(packageName)) return
        RESTRICTED_OPS.forEach { op ->
            exec("/system/bin/cmd appops set ${q(packageName)} $op allow")
        }
        exec("/system/bin/am set-standby-bucket ${q(packageName)} active")
        val safe = safeComponents(packageName, config.disabledComponents)
        for (component in safe) {
            exec("/system/bin/pm enable --user 0 ${q(component)}")
        }
    }

    private fun safeComponents(pkg: String, requested: Set<String>): List<String> {
        if (requested.isEmpty()) return emptyList()
        val activities = activitiesOf(pkg) ?: return emptyList()
        return requested.filter { component ->
            PrivilegedCommandPolicy.isValidComponent(pkg, component) &&
                component.substringAfter('/') !in activities
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Snapshot + disk persistence
    // ---------------------------------------------------------------------------------------------

    private fun currentSnapshot(): DaemonSnapshot = synchronized(snapshotLock) { snapshot }

    private fun setSnapshot(value: DaemonSnapshot) {
        synchronized(snapshotLock) { snapshot = value }
    }

    private fun updateSnapshotConfig(updated: ManagedAppConfig) {
        val next = synchronized(snapshotLock) {
            if (snapshot.configs[updated.packageName] == null) return@synchronized null
            snapshot.copy(configs = snapshot.configs + (updated.packageName to updated))
        }
        if (next != null) {
            setSnapshot(next)
            saveToDisk(next)
        }
    }

    private fun loadFromDisk(force: Boolean) {
        synchronized(fileLock) {
            if (!configFile.isFile) {
                if (force) setSnapshot(DaemonSnapshot(emptyMap(), emptySet()))
                return
            }
            val modified = configFile.lastModified()
            if (!force && modified == lastLoadedModified) return
            val text = runCatching { configFile.readText() }.getOrNull() ?: return
            val json = runCatching { JSONObject(text) }.getOrNull() ?: return
            setSnapshot(DaemonProtocol.parseSnapshot(json))
            lastLoadedModified = modified
        }
    }

    private fun reloadIfChanged() {
        synchronized(fileLock) {
            if (!configFile.isFile) return
            if (configFile.lastModified() == lastLoadedModified) return
        }
        loadFromDisk(force = false)
    }

    private fun saveToDisk(value: DaemonSnapshot) {
        synchronized(fileLock) {
            val encoded = DaemonProtocol.encodeSnapshotJson(value)
            runCatching {
                val parent = configFile.parentFile
                if (parent != null && !parent.exists()) parent.mkdirs()
                val temp = File(configFile.parentFile, configFile.name + ".tmp")
                temp.writeText(encoded)
                if (!temp.renameTo(configFile)) {
                    configFile.writeText(encoded)
                    temp.delete()
                }
            }.onFailure {
                runCatching { configFile.writeText(encoded) }
            }
            lastLoadedModified = configFile.lastModified()
        }
    }

    private companion object {
        const val MIN_DEBOUNCE_MS = 500L
        const val WATCH_INTERVAL_MS = 1_500L
        const val SYSTEM_VERIFY_INTERVAL_MS = 5_000L
        const val SYSTEM_STOP_ATTEMPTS = 3
        const val SYSTEM_STOP_DELAY_MS = 800L

        val RESTRICTED_OPS = listOf(
            "RUN_IN_BACKGROUND",
            "RUN_ANY_IN_BACKGROUND",
            "WAKE_LOCK",
            "START_FOREGROUND"
        )

        val FOREGROUND_REGEX = Regex("""\bu\d+\s+([A-Za-z0-9_.]+)/""")

        val TRANSIENT_PACKAGES = setOf(
            "com.android.systemui",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "android",
            "com.android.intentresolver",
            "com.google.android.intentresolver"
        )

        fun isValidForegroundPackage(pkg: String): Boolean =
            pkg.isNotEmpty() && pkg.length <= 200 && pkg.matches(Regex("""[A-Za-z0-9_.]+"""))

        fun isTransientPackage(pkg: String): Boolean = pkg in TRANSIENT_PACKAGES || pkg.contains("inputmethod")

        fun q(value: String): String = PrivilegedCommandPolicy.quote(value)
    }
}
