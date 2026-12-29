package io.github.ghazalyabiodun.ultimatefreeze.ui

import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import io.github.ghazalyabiodun.ultimatefreeze.UltimateFreezeApp
import io.github.ghazalyabiodun.ultimatefreeze.data.InstalledApp
import io.github.ghazalyabiodun.ultimatefreeze.data.InstalledAppLoader
import io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppConfig
import io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppConfigCodec
import io.github.ghazalyabiodun.ultimatefreeze.engine.AppRuntimeStatus
import io.github.ghazalyabiodun.ultimatefreeze.shizuku.ShizukuState
import io.github.ghazalyabiodun.ultimatefreeze.shizuku.ShizukuStatus
import io.github.ghazalyabiodun.ultimatefreeze.system.SystemSnapshot
import io.github.ghazalyabiodun.ultimatefreeze.util.AccessibilityStatus
import io.github.ghazalyabiodun.ultimatefreeze.util.AppFilter
import io.github.ghazalyabiodun.ultimatefreeze.util.AppFilters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** One row in the app list, combining static package data with live state. */
data class AppListItem(
    val app: InstalledApp,
    val config: ManagedAppConfig?,
    val status: AppRuntimeStatus?,
    val restorePending: Boolean
) {
    val isManaged: Boolean get() = config?.enabled == true
}

data class ShizukuUiState(
    val state: ShizukuState = ShizukuState(),
    val installed: Boolean = false
)

data class MemoryUiState(
    val snapshot: SystemSnapshot? = null,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val error: String? = null
)

data class MainUiState(
    val items: List<AppListItem> = emptyList(),
    val totalCount: Int = 0,
    val userCount: Int = 0,
    val systemCount: Int = 0,
    val managedCount: Int = 0,
    val frozenCount: Int = 0,
    val inGraceCount: Int = 0,
    val query: String = "",
    val filter: AppFilter = AppFilter.ALL,
    val configs: Map<String, ManagedAppConfig> = emptyMap(),
    val shizuku: ShizukuUiState = ShizukuUiState(),
    val accessibilityEnabled: Boolean = false,
    val loadingApps: Boolean = true
)

data class UiMessage(
    val text: String,
    val isError: Boolean = false
)

private data class BaseListSnapshot(
    val allItems: List<AppListItem>,
    val configs: Map<String, ManagedAppConfig>,
    val totalCount: Int,
    val userCount: Int,
    val systemCount: Int,
    val managedCount: Int,
    val frozenCount: Int,
    val inGraceCount: Int
)

private data class FilteredListSnapshot(
    val items: List<AppListItem>,
    val configs: Map<String, ManagedAppConfig>,
    val totalCount: Int,
    val userCount: Int,
    val systemCount: Int,
    val managedCount: Int,
    val frozenCount: Int,
    val inGraceCount: Int,
    val query: String,
    val filter: AppFilter
)

class MainViewModel(private val app: UltimateFreezeApp) : ViewModel() {

    private val installedApps = MutableStateFlow<List<InstalledApp>>(emptyList())
    private val loadingApps = MutableStateFlow(true)
    private val query = MutableStateFlow("")
    private val filter = MutableStateFlow(AppFilter.ALL)
    private val accessibilityEnabled = MutableStateFlow(false)
    private val shizukuInstalled = MutableStateFlow(false)

    private var loadJob: Job? = null
    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _memoryState = MutableStateFlow(MemoryUiState())
    val memoryState: StateFlow<MemoryUiState> = _memoryState.asStateFlow()
    private val memoryRefreshRequests = Channel<Unit>(Channel.CONFLATED)
    private var monitorJob: Job? = null
    private var monitoring = false

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 24)
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    private val baseList: Flow<BaseListSnapshot> = combine(
        installedApps,
        app.repository.configs,
        app.repository.pendingRestores,
        app.coordinator.runtimeStatus
    ) { apps, configs, pendingRestores, statuses ->
        val items = apps.map { installed ->
            AppListItem(
                app = installed,
                config = configs[installed.packageName],
                status = statuses[installed.packageName],
                restorePending = installed.packageName in pendingRestores
            )
        }
        BaseListSnapshot(
            allItems = items,
            configs = configs,
            totalCount = items.size,
            userCount = items.count { !it.app.isSystem },
            systemCount = items.count { it.app.isSystem },
            managedCount = items.count { it.isManaged },
            frozenCount = items.count { it.status == AppRuntimeStatus.LOCKED },
            inGraceCount = items.count {
                it.status == AppRuntimeStatus.GRACE || it.status == AppRuntimeStatus.STOPPING
            }
        )
    }

    private val filteredList: Flow<FilteredListSnapshot> = combine(
        baseList,
        query,
        filter
    ) { base, currentQuery, currentFilter ->
        FilteredListSnapshot(
            items = base.allItems.filter { item ->
                AppFilters.matches(item.app, item.config, currentQuery, currentFilter)
            },
            configs = base.configs,
            totalCount = base.totalCount,
            userCount = base.userCount,
            systemCount = base.systemCount,
            managedCount = base.managedCount,
            frozenCount = base.frozenCount,
            inGraceCount = base.inGraceCount,
            query = currentQuery,
            filter = currentFilter
        )
    }

    private val shizukuUi: Flow<ShizukuUiState> = combine(
        app.shizukuManager.state,
        shizukuInstalled
    ) { state, installed -> ShizukuUiState(state = state, installed = installed) }

    init {
        // Keep the UI state flow owned by the ViewModel so leaving the screen can release the
        // entire rendered list instead of retaining a cached stateIn snapshot in memory.
        viewModelScope.launch {
            combine(
                filteredList,
                shizukuUi,
                accessibilityEnabled,
                loadingApps
            ) { list, shizukuState, detectorEnabled, loading ->
                MainUiState(
                    items = list.items,
                    totalCount = list.totalCount,
                    userCount = list.userCount,
                    systemCount = list.systemCount,
                    managedCount = list.managedCount,
                    frozenCount = list.frozenCount,
                    inGraceCount = list.inGraceCount,
                    query = list.query,
                    filter = list.filter,
                    configs = list.configs,
                    shizuku = shizukuState,
                    accessibilityEnabled = detectorEnabled,
                    loadingApps = loading
                )
            }.collect { _uiState.value = it }
        }
        refreshSystemState()
        reloadApps()
        viewModelScope.launch {
            app.coordinator.events.collect { event ->
                _messages.emit(UiMessage(text = event.message, isError = event.isError))
            }
        }
    }

    /** Re-checks detector + Shizuku status; called on every screen resume. */
    fun refreshSystemState() {
        accessibilityEnabled.value = AccessibilityStatus.isExitDetectorEnabled(app)
        shizukuInstalled.value = app.shizukuManager.isShizukuInstalled()
        app.shizukuManager.refresh()
    }

    /** Reloads the complete installed-app list (user + system + core). */
    fun reloadApps() {
        loadJob?.cancel()
        loadingApps.value = true
        loadJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { InstalledAppLoader.load(app) }
            }
            result.onSuccess { apps -> installedApps.value = apps }
            result.onFailure {
                if (installedApps.value.isEmpty()) {
                    postMessage("Could not load the installed app list.", error = true)
                }
            }
            loadingApps.value = false
        }
    }

    /**
     * Starts live memory polling. Called only while the Memory screen is resumed, so the
     * shell probes never run in the background once the screen is hidden.
     */
    fun startMonitoring() {
        if (monitoring) return
        monitoring = true
        memoryRefreshRequests.tryReceive()
        monitorJob?.cancel()
        monitorJob = viewModelScope.launch {
            if (_memoryState.value.snapshot == null) {
                _memoryState.update { it.copy(loading = true) }
            }
            while (isActive) {
                val startedAt = SystemClock.elapsedRealtime()
                val result = app.statsLoader.load()
                // stopMonitoring() cancels this job and clears the snapshot; do not let an
                // in-flight binder call write state back after the screen was left.
                if (!isActive) break
                result.onSuccess { snapshot ->
                    _memoryState.value = MemoryUiState(snapshot = snapshot)
                }.onFailure { error ->
                    _memoryState.update { current ->
                        current.copy(
                            loading = false,
                            refreshing = false,
                            error = error.message ?: "Could not read memory stats"
                        )
                    }
                }
                val manual = withTimeoutOrNull(
                    (MEMORY_REFRESH_INTERVAL_MS - (SystemClock.elapsedRealtime() - startedAt)).coerceAtLeast(250L)
                ) {
                    memoryRefreshRequests.receive()
                }
                if (!isActive) break
                if (manual != null) {
                    _memoryState.update { it.copy(refreshing = true) }
                }
            }
        }
    }

    /** Stops polling and releases the snapshot so leaving the screen costs no retained data. */
    fun stopMonitoring() {
        monitoring = false
        monitorJob?.cancel()
        monitorJob = null
        memoryRefreshRequests.tryReceive()
        _memoryState.value = MemoryUiState()
    }

    /** Requests an immediate snapshot refresh while monitoring is active. */
    fun refreshMemory() {
        if (!monitoring) return
        _memoryState.update { it.copy(refreshing = true) }
        memoryRefreshRequests.trySend(Unit)
    }

    /** Releases the rendered list, query state and icon bitmaps when the UI leaves foreground. */
    fun releaseUiState() {
        stopMonitoring()
        loadJob?.cancel()
        loadJob = null
        installedApps.value = emptyList()
        loadingApps.value = false
        AppIconCache.clear()
        _uiState.value = MainUiState(loadingApps = false)
    }

    /** Keeps the list but drops decoded icon bitmaps under foreground memory pressure. */
    fun releaseIconCache() {
        AppIconCache.clear()
    }

    override fun onCleared() {
        stopMonitoring()
        loadJob?.cancel()
        loadJob = null
        installedApps.value = emptyList()
        AppIconCache.clear()
        super.onCleared()
    }

    fun setQuery(value: String) {
        query.value = value
    }

    fun setFilter(value: AppFilter) {
        filter.value = value
    }

    /** Contextual action on the Shizuku hero card. */
    fun onShizukuAction() {
        when (app.shizukuManager.state.value.status) {
            ShizukuStatus.NOT_RUNNING -> app.shizukuManager.openShizukuOrSetup()
            ShizukuStatus.RUNNING -> {
                if (!app.shizukuManager.requestPermission()) {
                    postMessage("Shizuku is not running. Start Shizuku and try again.", error = true)
                }
            }
            ShizukuStatus.PERMISSION_GRANTED -> app.shizukuManager.refresh()
        }
    }

    fun openAccessibilitySettings() {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }
            .onFailure { postMessage("Could not open accessibility settings.", error = true) }
    }

    fun setAppEnabled(packageName: String, enabled: Boolean) {
        viewModelScope.launch {
            app.coordinator.setAppEnabled(packageName, enabled)
        }
    }

    fun setGrace(packageName: String, seconds: Int) {
        val clamped = seconds.coerceIn(0, ManagedAppConfigCodec.MAX_GRACE_SECONDS)
        updateConfig(packageName) { it.copy(gracePeriodSeconds = clamped) }
    }

    fun setHardLockBackground(packageName: String, enabled: Boolean) {
        updateConfig(packageName) { it.copy(hardLockBackground = enabled) }
    }

    fun setDisableWakeComponents(packageName: String, enabled: Boolean) {
        updateConfig(packageName) { it.copy(disableWakeComponents = enabled) }
    }

    fun setKeepComponentsDisabledWhileClosedOnly(packageName: String, enabled: Boolean) {
        updateConfig(packageName) { it.copy(keepComponentsDisabledWhileClosedOnly = enabled) }
    }

    fun lockNow(packageName: String) {
        viewModelScope.launch { app.coordinator.lockNow(packageName) }
    }

    fun turnOffAndRestore(packageName: String) {
        viewModelScope.launch { app.coordinator.setAppEnabled(packageName, false) }
    }

    private fun updateConfig(packageName: String, transform: (ManagedAppConfig) -> ManagedAppConfig) {
        viewModelScope.launch {
            app.coordinator.updateConfig(packageName, transform)
        }
    }

    private fun postMessage(text: String, error: Boolean = false) {
        _messages.tryEmit(UiMessage(text = text, isError = error))
    }

    private companion object {
        const val MEMORY_REFRESH_INTERVAL_MS = 4_000L
    }

    class Factory(private val app: UltimateFreezeApp) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(MainViewModel::class.java)) {
                "Unknown ViewModel class: ${modelClass.name}"
            }
            return MainViewModel(app) as T
        }
    }
}
