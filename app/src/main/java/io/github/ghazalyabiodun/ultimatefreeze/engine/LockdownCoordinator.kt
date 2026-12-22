package io.github.ghazalyabiodun.ultimatefreeze.engine

import android.content.Context
import android.os.SystemClock
import android.view.inputmethod.InputMethodManager
import io.github.ghazalyabiodun.ultimatefreeze.data.InstalledAppLoader
import io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppConfig
import io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppRepository
import io.github.ghazalyabiodun.ultimatefreeze.shizuku.ShizukuManager
import io.github.ghazalyabiodun.ultimatefreeze.util.Formats
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.coroutineContext

enum class AppRuntimeStatus {
    /** Saved but not yet applied because Shizuku is not connected. */
    PENDING,

    /** All configured layers are applied and the process has been force-stopped. */
    LOCKED,

    /** The app is currently on screen. */
    ACTIVE,

    /** The user left the app and its exit grace timer is counting down. */
    GRACE,

    /** The stop engine is running right now. */
    STOPPING,

    /** The user turned the app off and restoration is running. */
    RESTORING,

    /** Turned off, but Shizuku is unavailable so restoration is queued. */
    RESTORE_PENDING,

    /** The last privileged operation failed. */
    ERROR
}

data class CoordinatorEvent(
    val message: String,
    val isError: Boolean = false
)

private enum class EnforceReason { EXIT, ENABLE, MANUAL, CONFIG_CHANGE, RECONCILE }

/**
 * Central state machine for foreground detection, grace timers, the 3-layer stop engine and
 * restoration. It lives for the lifetime of the app process and is shared by the UI and the
 * accessibility service.
 */
class LockdownCoordinator(
    context: Context,
    private val repository: ManagedAppRepository,
    private val shizuku: ShizukuManager,
    private val engine: LockdownEngine,
    private val scope: CoroutineScope
) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val mutex = Mutex()

    /** Pending grace-timer coroutines keyed by package. Always touched on the main thread. */
    private val pendingKillJobs = mutableMapOf<String, Job>()

    /** Invalidates an in-flight stop when the same app is re-entered or re-scheduled. */
    private val packageEpochs = mutableMapOf<String, Long>()

    private val _runtimeStatus = MutableStateFlow<Map<String, AppRuntimeStatus>>(emptyMap())
    val runtimeStatus: StateFlow<Map<String, AppRuntimeStatus>> = _runtimeStatus.asStateFlow()

    private val _events = MutableSharedFlow<CoordinatorEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<CoordinatorEvent> = _events.asSharedFlow()

    private var configs: Map<String, ManagedAppConfig> = emptyMap()
    private var pendingRestores: Set<String> = emptySet()

    @Volatile
    private var currentForeground: String? = prefs.getString(KEY_LAST_FOREGROUND, null)

    @Volatile
    private var foregroundObserver: ((String) -> Unit)? = null

    private var imePackages: Set<String> = emptySet()
    private var imePackagesCheckedAt = 0L
    private var started = false

    /** Starts observing persisted configuration and the Shizuku connection. Idempotent. */
    fun start() {
        if (started) return
        started = true

        scope.launch {
            repository.configs.collect { newConfigs -> onConfigsChanged(newConfigs) }
        }
        scope.launch {
            repository.pendingRestores.collect { pending -> onPendingRestoresChanged(pending) }
        }
        scope.launch {
            shizuku.state
                .map { it.serviceConnected }
                .distinctUntilChanged()
                .collect { connected ->
                    if (connected) reconcileAll()
                    else onServiceLost()
                }
        }
    }

    /** Foreground package currently tracked by the event-driven exit detector. */
    fun currentForegroundPackage(): String? = currentForeground

    /** Mirrors resolved foreground transitions to the detached privileged daemon. */
    fun setForegroundObserver(observer: (String) -> Unit) {
        foregroundObserver = observer
    }

    /** Drops small cached lookups when the system asks the process to trim memory. */
    fun trimMemory() {
        imePackages = emptySet()
        imePackagesCheckedAt = 0L
    }

    // ---------------------------------------------------------------------------------------------
    // Foreground tracking (driven exclusively by AppExitAccessibilityService)
    // ---------------------------------------------------------------------------------------------

    /**
     * Called for every TYPE_WINDOW_STATE_CHANGED event. Transient system windows are ignored so a
     * notification shade, keyboard, or permission dialog never counts as leaving a managed app.
     */
    fun onForegroundPackageChanged(packageName: String) {
        if (packageName.isBlank()) return
        if (isTransientPackage(packageName)) return

        // Keep the detached daemon's failover state in sync with every real window change.
        runCatching { foregroundObserver?.invoke(packageName) }

        val previous = currentForeground
        if (packageName == previous) {
            // Same app, different window/activity. Make sure a restored process reflects the
            // current foreground state without touching timers.
            val sameConfig = configs[packageName]
            if (sameConfig?.enabled == true && _runtimeStatus.value[packageName] == null) {
                onManagedAppEntered(sameConfig)
            } else if (sameConfig == null) {
                resolveEnteredPackage(packageName)
            }
            return
        }

        currentForeground = packageName
        prefs.edit().putString(KEY_LAST_FOREGROUND, packageName).apply()

        if (previous != null) {
            handleLeftPackage(previous)
        }
        handleEnteredPackage(packageName)
    }

    /**
     * Resolves the left package from the reactive snapshot, falling back to the persisted
     * DataStore flow when the accessibility event races ahead of the initial config emission.
     */
    private fun handleLeftPackage(packageName: String) {
        val known = configs[packageName]
        if (known?.enabled == true) {
            scheduleExitKill(known)
            return
        }
        scope.launch {
            val fresh = repository.config(packageName) ?: return@launch
            if (fresh.enabled && currentForeground != packageName) {
                scheduleExitKill(fresh)
            }
        }
    }

    private fun handleEnteredPackage(packageName: String) {
        val known = configs[packageName]
        if (known?.enabled == true) {
            onManagedAppEntered(known)
            return
        }
        resolveEnteredPackage(packageName)
    }

    private fun resolveEnteredPackage(packageName: String) {
        scope.launch {
            val fresh = repository.config(packageName) ?: return@launch
            if (fresh.enabled && currentForeground == packageName) {
                onManagedAppEntered(fresh)
            }
        }
    }

    private fun onManagedAppEntered(config: ManagedAppConfig) {
        val packageName = config.packageName
        cancelPendingKill(packageName)
        bumpEpoch(packageName)
        setStatus(packageName, AppRuntimeStatus.ACTIVE)

        // In open-window mode, tracked wake components are restored while the app is on screen.
        val needsEnable = config.disableWakeComponents && config.keepComponentsDisabledWhileClosedOnly ||
            !config.disableWakeComponents
        if (!needsEnable || config.disabledComponents.isEmpty()) return

        scope.launch {
            mutex.withLock {
                val fresh = repository.config(packageName) ?: return@withLock
                if (!fresh.enabled || currentForeground != packageName) return@withLock
                applyForegroundStateLocked(fresh)
            }
        }
    }

    private fun scheduleExitKill(config: ManagedAppConfig) {
        val packageName = config.packageName
        cancelPendingKill(packageName)
        val epoch = bumpEpoch(packageName)
        val waitMs = Formats.effectiveDelayMs(config.gracePeriodSeconds)
        setStatus(packageName, AppRuntimeStatus.GRACE)

        val job = scope.launch {
            val thisJob = coroutineContext[Job]
            try {
                delay(waitMs)
                if (currentForeground == packageName) return@launch
                if (packageEpochs[packageName] != epoch) return@launch
                performExitLockdown(packageName, epoch)
            } finally {
                // Always release completed/cancelled bookkeeping so a stale entry can never
                // block or shadow a fresh exit timer for the same package.
                if (pendingKillJobs[packageName] === thisJob) {
                    pendingKillJobs.remove(packageName)
                    if (packageEpochs[packageName] == epoch) {
                        packageEpochs.remove(packageName)
                    }
                }
            }
        }
        pendingKillJobs[packageName] = job
    }

    private suspend fun performExitLockdown(packageName: String, epoch: Long) {
        mutex.withLock {
            // Re-check everything after acquiring the lock. The app may have been re-entered,
            // turned off, or re-scheduled while the timer was waiting.
            if (currentForeground == packageName) return
            if (packageEpochs[packageName] != epoch) return
            val fresh = repository.config(packageName) ?: return
            if (!fresh.enabled) return
            enforceLockdownLocked(fresh, EnforceReason.EXIT)
        }
    }

    private fun cancelPendingKill(packageName: String) {
        pendingKillJobs.remove(packageName)?.cancel()
    }

    private fun bumpEpoch(packageName: String): Long {
        val next = (packageEpochs[packageName] ?: 0L) + 1L
        packageEpochs[packageName] = next
        return next
    }

    private fun isTransientPackage(packageName: String): Boolean {
        if (packageName in STATIC_TRANSIENT_PACKAGES) return true
        val now = SystemClock.elapsedRealtime()
        if (imePackages.isEmpty() || now - imePackagesCheckedAt > IME_REFRESH_MS) {
            imePackagesCheckedAt = now
            imePackages = runCatching {
                val inputMethodManager = appContext.getSystemService(InputMethodManager::class.java)
                inputMethodManager.enabledInputMethodList.map { it.packageName }.toSet()
            }.getOrDefault(emptySet())
        }
        return packageName in imePackages
    }

    // ---------------------------------------------------------------------------------------------
    // UI-facing operations
    // ---------------------------------------------------------------------------------------------

    suspend fun setAppEnabled(packageName: String, enabled: Boolean) {
        if (enabled) enableApp(packageName) else disableApp(packageName)
    }

    private suspend fun enableApp(packageName: String) {
        if (InstalledAppLoader.isProtectedPackage(appContext, packageName)) {
            emit("Ultimate Freeze, Shizuku and the Android framework are protected and cannot be managed.", error = true)
            return
        }
        mutex.withLock {
            val existing = repository.config(packageName) ?: ManagedAppConfig(packageName = packageName)
            val config = existing.copy(enabled = true)
            repository.upsert(config)
            configs = configs + (packageName to config)
            pendingRestores = pendingRestores - packageName
            setStatus(packageName, AppRuntimeStatus.PENDING)

            if (currentForeground == packageName) {
                applyForegroundStateLocked(config)
            } else {
                enforceConfigLocked(config, EnforceReason.ENABLE, announceSuccess = true)
            }
        }
    }

    private suspend fun disableApp(packageName: String) {
        mutex.withLock {
            cancelPendingKill(packageName)
            bumpEpoch(packageName)
            val existing = repository.config(packageName) ?: configs[packageName]
            if (existing == null) {
                removeStatus(packageName)
                return
            }
            val disabled = repository.markDisabledPendingRestore(packageName)
            configs = configs + (packageName to disabled)
            pendingRestores = pendingRestores + packageName
            setStatus(packageName, AppRuntimeStatus.RESTORE_PENDING)
            restoreLocked(disabled, announceSuccess = true)
        }
    }

    /**
     * Saves tuning changes. Grace-only changes simply update persistence; layer or component-mode
     * changes are reconciled immediately (unless the app is on screen, in which case it is never
     * force-stopped by a settings edit).
     */
    suspend fun updateConfig(packageName: String, transform: (ManagedAppConfig) -> ManagedAppConfig) {
        mutex.withLock {
            val existing = repository.config(packageName) ?: configs[packageName] ?: return
            if (!existing.enabled) return

            val transformed = transform(existing)
            val incoming = transformed.copy(
                packageName = packageName,
                enabled = true,
                gracePeriodSeconds = transformed.gracePeriodSeconds.coerceIn(
                    0,
                    io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppConfigCodec.MAX_GRACE_SECONDS
                ),
                disabledComponents = existing.disabledComponents,
                wakeComponents = existing.wakeComponents
            )
            if (incoming == existing) return
            repository.upsert(incoming)
            configs = configs + (packageName to incoming)

            val layersChanged = existing.hardLockBackground != incoming.hardLockBackground ||
                existing.disableWakeComponents != incoming.disableWakeComponents
            val modeChanged = existing.keepComponentsDisabledWhileClosedOnly != incoming.keepComponentsDisabledWhileClosedOnly
            if (!layersChanged && !modeChanged) return

            if (currentForeground == packageName) {
                if (layersChanged && !incoming.hardLockBackground) {
                    engine.restoreSystemRestrictions(packageName)
                }
                applyForegroundStateLocked(incoming)
                return
            }

            enforceConfigLocked(incoming, EnforceReason.CONFIG_CHANGE, announceSuccess = false)
        }
    }

    /** "Stop & lock now" from the configuration sheet. */
    suspend fun lockNow(packageName: String) {
        mutex.withLock {
            val config = repository.config(packageName) ?: return
            if (!config.enabled) return
            cancelPendingKill(packageName)
            bumpEpoch(packageName)
            enforceConfigLocked(config, EnforceReason.MANUAL, announceSuccess = true)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Engine orchestration (all called while holding [mutex] unless noted)
    // ---------------------------------------------------------------------------------------------

    private suspend fun reconcileAll() {
        mutex.withLock {
            // Drop configurations for packages that were uninstalled.
            val (initialConfigs, initialPending) = repository.snapshot()
            for (packageName in initialConfigs.keys + initialPending) {
                if (!InstalledAppLoader.isPackageInstalled(appContext.packageManager, packageName)) {
                    cancelPendingKill(packageName)
                    bumpEpoch(packageName)
                    repository.remove(packageName)
                    removeStatus(packageName)
                }
            }

            val (snapshotConfigs, snapshotPending) = repository.snapshot()

            // Pending restores always run first.
            for (packageName in snapshotPending) {
                val config = snapshotConfigs[packageName]
                if (config == null) {
                    repository.clearPendingRestore(packageName)
                    removeStatus(packageName)
                    continue
                }
                if (config.enabled) {
                    // Re-enabled before the restore ran; the enabled path takes precedence.
                    repository.clearPendingRestore(packageName)
                    continue
                }
                restoreLocked(config, announceSuccess = false)
            }

            // Re-apply all enabled apps, skipping whichever app is currently on screen.
            val enabledConfigs = repository.configs.first().values.filter { it.enabled }
            for (config in enabledConfigs) {
                val packageName = config.packageName
                if (packageName == currentForeground) {
                    applyForegroundStateLocked(config)
                } else {
                    enforceConfigLocked(config, EnforceReason.RECONCILE, announceSuccess = false)
                }
            }

            // If the foreground app was a managed app while Shizuku was down, its open-window
            // components were restored above. Nothing else to do until the user leaves it.
            removeOrphanStatuses()
        }
    }

    /**
     * Makes the on-screen app's component state match its configuration without killing it.
     * Tracked components are re-enabled when the component layer is off or when the app uses
     * open-window mode.
     */
    private suspend fun applyForegroundStateLocked(config: ManagedAppConfig) {
        val packageName = config.packageName
        setStatus(packageName, AppRuntimeStatus.ACTIVE)

        val shouldEnableComponents = !config.disableWakeComponents ||
            config.keepComponentsDisabledWhileClosedOnly
        if (!shouldEnableComponents || config.disabledComponents.isEmpty()) return

        val outcome = engine.enableComponents(packageName, config.disabledComponents)
        if (!outcome.invoked) return
        val enabled = outcome.enabledOrDisabledComponents
        val remaining = config.disabledComponents - enabled
        if (remaining != config.disabledComponents) {
            // Keep wakeComponents: the same saved wake set is disabled again on every exit.
            val updated = config.copy(disabledComponents = remaining)
            repository.upsert(updated)
            configs = configs + (packageName to updated)
        }
        // A failure here is retried on the next Shizuku reconnect; the app stays usable.
    }

    /**
     * Enforces the currently configured layers. Used for enable, manual lock, config edits and
     * reconnect reconciliation. Handles turning layers OFF as well as ON.
     */
    private suspend fun enforceConfigLocked(
        initial: ManagedAppConfig,
        reason: EnforceReason,
        announceSuccess: Boolean
    ) {
        var config = initial
        val packageName = config.packageName

        // If the system restriction layer is off, clear any AppOps/bucket lock left from before.
        if (!config.hardLockBackground) {
            val restoreOutcome = engine.restoreSystemRestrictions(packageName)
            if (restoreOutcome.failure != null) {
                setStatus(packageName, AppRuntimeStatus.PENDING)
                if (announceSuccess) {
                    emit("Shizuku unavailable — ${labelFor(packageName)} will be updated on reconnect.", error = true)
                }
                return
            }
        }

        // If the component layer is off, restore anything it had disabled before continuing.
        if (!config.disableWakeComponents &&
            (config.disabledComponents.isNotEmpty() || config.wakeComponents.isNotEmpty())
        ) {
            if (config.disabledComponents.isNotEmpty()) {
                val enableOutcome = engine.enableComponents(packageName, config.disabledComponents)
                if (!enableOutcome.invoked) {
                    setStatus(packageName, AppRuntimeStatus.PENDING)
                    if (announceSuccess) {
                        emit("Shizuku unavailable — ${labelFor(packageName)} will be updated on reconnect.", error = true)
                    }
                    return
                }
                val remaining = config.disabledComponents - enableOutcome.enabledOrDisabledComponents
                if (remaining != config.disabledComponents) {
                    config = config.copy(disabledComponents = remaining)
                    repository.upsert(config)
                    configs = configs + (packageName to config)
                }
            }
            if (config.disabledComponents.isEmpty() && config.wakeComponents.isNotEmpty()) {
                config = config.copy(wakeComponents = emptySet())
                repository.upsert(config)
                configs = configs + (packageName to config)
            }
        }

        enforceLockdownLocked(config, reason, announceSuccess)
    }

    /** Runs layer 1, 2 and 3 through the UserService and persists the exact disabled set. */
    private suspend fun enforceLockdownLocked(
        config: ManagedAppConfig,
        reason: EnforceReason,
        announceSuccess: Boolean = false
    ) {
        val packageName = config.packageName
        setStatus(packageName, AppRuntimeStatus.STOPPING)
        // Submit both currently-disabled components and the saved wake set; the engine also
        // scans fresh. This re-disables saved wake components on every exit, not only on enable.
        val knownDisabled = if (config.disableWakeComponents) {
            config.disabledComponents + config.wakeComponents
        } else {
            emptySet()
        }
        val outcome = engine.applyLockdown(config, knownDisabled)

        if (!outcome.invoked) {
            setStatus(packageName, AppRuntimeStatus.PENDING)
            if (announceSuccess) {
                emit(
                    "Could not reach the privileged service for ${labelFor(packageName)}. It will retry on reconnect.",
                    error = true
                )
            }
            return
        }

        if (outcome.applied) {
            val updated = if (config.disableWakeComponents) {
                config.copy(
                    enabled = true,
                    disabledComponents = outcome.disabledComponents,
                    wakeComponents = outcome.wakeComponents
                )
            } else {
                config.copy(enabled = true, wakeComponents = emptySet())
            }
            repository.upsert(updated)
            configs = configs + (packageName to updated)
            setStatus(packageName, AppRuntimeStatus.LOCKED)

            if (announceSuccess) {
                val label = labelFor(packageName)
                val message = when (reason) {
                    EnforceReason.EXIT -> "$label frozen in the background"
                    EnforceReason.MANUAL -> "$label stopped and locked down"
                    EnforceReason.ENABLE -> "$label is now managed — locked down"
                    else -> "$label locked down"
                }
                emit(message)
            }
            if (outcome.errors.isNotEmpty()) {
                emit(
                    "${labelFor(packageName)} locked with warnings: ${outcome.errors.first()}",
                    error = true
                )
            }
        } else {
            setStatus(packageName, AppRuntimeStatus.ERROR)
            val detail = outcome.failure
                ?: outcome.errors.firstOrNull()
                ?: "force-stop failed"
            emit("Could not lock down ${labelFor(packageName)}: $detail", error = true)
        }
    }

    private suspend fun restoreLocked(config: ManagedAppConfig, announceSuccess: Boolean) {
        val packageName = config.packageName
        setStatus(packageName, AppRuntimeStatus.RESTORING)
        val outcome = engine.restoreApp(packageName, config.disabledComponents)
        if (!outcome.invoked) {
            setStatus(packageName, AppRuntimeStatus.RESTORE_PENDING)
            if (announceSuccess) {
                emit("Shizuku is not connected — restore queued for ${labelFor(packageName)}.", error = true)
            }
            return
        }

        if (outcome.ok) {
            repository.remove(packageName)
            configs = configs - packageName
            pendingRestores = pendingRestores - packageName
            removeStatus(packageName)
            if (announceSuccess) {
                emit("${labelFor(packageName)} restored — AppOps, standby bucket and wake components are back to normal.")
            }
            if (outcome.errors.isNotEmpty()) {
                emit(
                    "Restore warning for ${labelFor(packageName)}: ${outcome.errors.first()}",
                    error = true
                )
            }
        } else {
            val remaining = config.disabledComponents - outcome.enabledOrDisabledComponents
            if (remaining != config.disabledComponents) {
                val updated = config.copy(disabledComponents = remaining)
                repository.upsert(updated)
                configs = configs + (packageName to updated)
            }
            setStatus(packageName, AppRuntimeStatus.RESTORE_PENDING)
            if (announceSuccess) {
                val detail = outcome.failure
                    ?: outcome.errors.firstOrNull()
                    ?: "some components could not be restored"
                emit("Could not fully restore ${labelFor(packageName)}: $detail", error = true)
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Reactive state
    // ---------------------------------------------------------------------------------------------

    private fun onConfigsChanged(newConfigs: Map<String, ManagedAppConfig>) {
        val previous = configs
        configs = newConfigs

        for ((packageName, oldConfig) in previous) {
            val current = newConfigs[packageName]
            if (oldConfig.enabled && (current == null || !current.enabled)) {
                cancelPendingKill(packageName)
                packageEpochs.remove(packageName)
            }
        }

        val nextStatuses = _runtimeStatus.value.toMutableMap()
        for ((packageName, config) in newConfigs) {
            if (config.enabled && nextStatuses[packageName] == null) {
                nextStatuses[packageName] = AppRuntimeStatus.PENDING
            }
            if (!config.enabled && packageName in pendingRestores && nextStatuses[packageName] == null) {
                nextStatuses[packageName] = AppRuntimeStatus.RESTORE_PENDING
            }
        }
        for (packageName in nextStatuses.keys.toList()) {
            if (newConfigs[packageName] == null && packageName !in pendingRestores) {
                nextStatuses.remove(packageName)
            }
        }
        _runtimeStatus.value = nextStatuses

        // If DataStore emitted after the first window event, catch up the foreground app now.
        val foreground = currentForeground
        val foregroundConfig = foreground?.let { newConfigs[it] }
        if (foreground != null &&
            foregroundConfig?.enabled == true &&
            _runtimeStatus.value[foreground] == null
        ) {
            onManagedAppEntered(foregroundConfig)
        }
    }

    private fun onPendingRestoresChanged(pending: Set<String>) {
        pendingRestores = pending
        val nextStatuses = _runtimeStatus.value.toMutableMap()
        for (packageName in pending) {
            if (configs[packageName]?.enabled != true && nextStatuses[packageName] == null) {
                nextStatuses[packageName] = AppRuntimeStatus.RESTORE_PENDING
            }
        }
        for ((packageName, status) in _runtimeStatus.value) {
            val config = configs[packageName]
            if (status == AppRuntimeStatus.RESTORE_PENDING &&
                config?.enabled != true &&
                packageName !in pending
            ) {
                nextStatuses.remove(packageName)
            }
        }
        _runtimeStatus.value = nextStatuses
    }

    private fun onServiceLost() {
        _runtimeStatus.update { statuses ->
            statuses.mapValues { (_, status) ->
                if (status == AppRuntimeStatus.STOPPING) AppRuntimeStatus.PENDING else status
            }
        }
    }

    private fun removeOrphanStatuses() {
        val enabled = configs.filterValues { it.enabled }.keys
        _runtimeStatus.update { statuses ->
            statuses.filterKeys { packageName ->
                packageName in enabled || packageName in pendingRestores
            }
        }
    }

    private fun setStatus(packageName: String, status: AppRuntimeStatus) {
        _runtimeStatus.update { it + (packageName to status) }
    }

    private fun removeStatus(packageName: String) {
        _runtimeStatus.update { it - packageName }
    }

    private fun emit(message: String, error: Boolean = false) {
        _events.tryEmit(CoordinatorEvent(message = message, isError = error))
    }

    private fun labelFor(packageName: String): String {
        return runCatching {
            val manager = appContext.packageManager
            @Suppress("DEPRECATION")
            val info = manager.getApplicationInfo(packageName, 0)
            manager.getApplicationLabel(info).toString().trim()
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: packageName
    }

    private companion object {
        const val PREFS_NAME = "ultimate_freeze_foreground"
        const val KEY_LAST_FOREGROUND = "last_foreground_package"
        const val IME_REFRESH_MS = 60_000L

        /** Windows that float above an app and must never count as leaving it. */
        val STATIC_TRANSIENT_PACKAGES = setOf(
            "com.android.systemui",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.packageinstaller",
            "com.google.android.packageinstaller",
            "android",
            "com.android.intentresolver",
            "com.google.android.intentresolver"
        )
    }
}
