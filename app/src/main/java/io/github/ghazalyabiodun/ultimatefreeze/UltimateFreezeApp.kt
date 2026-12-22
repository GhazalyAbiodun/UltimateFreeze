package io.github.ghazalyabiodun.ultimatefreeze

import android.app.Application
import io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppRepository
import io.github.ghazalyabiodun.ultimatefreeze.engine.LockdownCoordinator
import io.github.ghazalyabiodun.ultimatefreeze.engine.LockdownEngine
import io.github.ghazalyabiodun.ultimatefreeze.engine.WakeComponentScanner
import io.github.ghazalyabiodun.ultimatefreeze.shizuku.ShizukuManager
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

    override fun onCreate() {
        super.onCreate()
        repository = ManagedAppRepository(this)
        shizukuManager = ShizukuManager(this)
        scanner = WakeComponentScanner(this)
        val engine = LockdownEngine(this, shizukuManager, scanner)
        coordinator = LockdownCoordinator(this, repository, shizukuManager, engine, appScope)
        coordinator.start()
    }
}
