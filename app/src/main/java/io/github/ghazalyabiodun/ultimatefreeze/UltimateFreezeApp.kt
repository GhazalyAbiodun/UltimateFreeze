package io.github.ghazalyabiodun.ultimatefreeze

import android.app.Application
import io.github.ghazalyabiodun.ultimatefreeze.daemon.DaemonIpcClient
import io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppRepository
import io.github.ghazalyabiodun.ultimatefreeze.engine.LockdownCoordinator
import io.github.ghazalyabiodun.ultimatefreeze.engine.LockdownEngine
import io.github.ghazalyabiodun.ultimatefreeze.engine.WakeComponentScanner
import io.github.ghazalyabiodun.ultimatefreeze.shizuku.ShizukuManager
import io.github.ghazalyabiodun.ultimatefreeze.system.SystemStatsLoader
import io.github.ghazalyabiodun.ultimatefreeze.ui.AppIconCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Application-scoped graph. The repository, Shizuku connection and lockdown coordinator live
 * for the whole process so exit timers keep working while the UI is closed and the accessibility
 * service and UI share one connected UserService.
 */
class UltimateFreezeApp : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var repository: ManagedAppRepository
        private set

    lateinit var shizukuManager: ShizukuManager
        private set

    lateinit var coordinator: LockdownCoordinator
        private set

    lateinit var scanner: WakeComponentScanner
        private set

    lateinit var daemonIpcClient: DaemonIpcClient
        private set

    lateinit var statsLoader: SystemStatsLoader
        private set

    override fun onCreate() {
        super.onCreate()
        repository = ManagedAppRepository(this)
        shizukuManager = ShizukuManager(this)
        statsLoader = SystemStatsLoader(this, shizukuManager)
        scanner = WakeComponentScanner(this)
        val engine = LockdownEngine(this, shizukuManager, scanner)
        coordinator = LockdownCoordinator(this, repository, shizukuManager, engine, appScope)
        daemonIpcClient = DaemonIpcClient(
            context = this,
            repository = repository,
            shizukuManager = shizukuManager,
            scope = appScope,
            foregroundProvider = { coordinator.currentForegroundPackage() }
        )
        coordinator.setForegroundObserver(daemonIpcClient::notifyForeground)
        coordinator.start()
        daemonIpcClient.start()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        AppIconCache.clear()
        coordinator.trimMemory()
    }
}
