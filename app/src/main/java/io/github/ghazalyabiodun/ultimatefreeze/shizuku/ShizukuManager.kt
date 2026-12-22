package io.github.ghazalyabiodun.ultimatefreeze.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import io.github.ghazalyabiodun.ultimatefreeze.BuildConfig
import io.github.ghazalyabiodun.ultimatefreeze.data.InstalledAppLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

enum class ShizukuStatus(val label: String) {
    NOT_RUNNING("Not Running"),
    RUNNING("Running"),
    PERMISSION_GRANTED("Permission Granted")
}

data class ShizukuState(
    val binderAlive: Boolean = false,
    val permissionGranted: Boolean = false,
    val serviceConnected: Boolean = false,
    val serviceConnecting: Boolean = false,
    val version: Int? = null,
    val lastError: String? = null
) {
    val status: ShizukuStatus
        get() = when {
            !binderAlive -> ShizukuStatus.NOT_RUNNING
            !permissionGranted -> ShizukuStatus.RUNNING
            else -> ShizukuStatus.PERMISSION_GRANTED
        }

    val engineReady: Boolean
        get() = status == ShizukuStatus.PERMISSION_GRANTED && serviceConnected
}

/**
 * Owns the Shizuku binder listeners and the privileged UserService connection.
 *
 * The connection is shared by the UI process and the accessibility service (both run in the
 * same app process), so the UserService stays bound even when the activity is closed.
 */
class ShizukuManager(context: Context) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()

    private val _state = MutableStateFlow(ShizukuState())
    val state: StateFlow<ShizukuState> = _state.asStateFlow()

    private var service: IUltimateFreezeService? = null
    private var binding = false

    private val serviceArgs: Shizuku.UserServiceArgs by lazy {
        Shizuku.UserServiceArgs(
            ComponentName(appContext.packageName, UltimateFreezeUserService::class.java.name)
        )
            .daemon(false)
            .processNameSuffix("freeze")
            .tag("ultimate_freeze_lockdown")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refresh()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        mainHandler.post { handleBinderDead() }
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
        if (requestCode == PERMISSION_REQUEST_CODE) refresh()
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val remote = runCatching { IUltimateFreezeService.Stub.asInterface(binder) }.getOrNull()
            synchronized(lock) {
                binding = false
                service = remote
            }
            _state.update {
                it.copy(
                    serviceConnected = remote != null,
                    serviceConnecting = false,
                    lastError = if (remote == null) "Shizuku returned an empty UserService binder" else null
                )
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            onRemoteLost("Privileged UserService disconnected")
        }

        override fun onBindingDied(name: ComponentName?) {
            onRemoteLost("Privileged UserService binding died")
            mainHandler.postDelayed({ refresh() }, REBIND_DELAY_MS)
        }

        override fun onNullBinding(name: ComponentName?) {
            onRemoteLost("Shizuku could not start the privileged UserService")
        }
    }

    init {
        runCatching { Shizuku.addBinderReceivedListenerSticky(binderReceivedListener) }
            .onFailure { Log.w(TAG, "Unable to register Shizuku binder listener", it) }
        runCatching { Shizuku.addBinderDeadListener(binderDeadListener) }
        runCatching { Shizuku.addRequestPermissionResultListener(permissionResultListener) }
        refresh()
    }

    /** Re-reads binder and permission state, then binds the UserService when possible. */
    fun refresh() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            refreshOnMain()
        } else {
            mainHandler.post { refreshOnMain() }
        }
    }

    private fun refreshOnMain() {
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val version = if (alive) runCatching { Shizuku.getVersion() }.getOrNull() else null
        val granted = alive && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)

        _state.update { current ->
            current.copy(
                binderAlive = alive,
                permissionGranted = granted,
                version = version,
                lastError = if (alive) current.lastError else null
            )
        }

        if (!alive) {
            dropBinding(updateState = true, error = null)
            return
        }
        if (granted) {
            bindIfNeeded()
        } else {
            dropBinding(updateState = false, error = null)
            _state.update {
                it.copy(serviceConnected = false, serviceConnecting = false)
            }
        }
    }

    private fun bindIfNeeded() {
        val snapshot = _state.value
        if (!snapshot.binderAlive || !snapshot.permissionGranted) return
        synchronized(lock) {
            if (binding || service != null) return
            binding = true
        }
        _state.update { it.copy(serviceConnecting = true, lastError = null) }
        runCatching {
            Shizuku.bindUserService(serviceArgs, serviceConnection)
        }.onFailure { error ->
            synchronized(lock) {
                binding = false
                service = null
            }
            _state.update {
                it.copy(
                    serviceConnected = false,
                    serviceConnecting = false,
                    lastError = "Could not bind the privileged UserService: ${error.message ?: error.javaClass.simpleName}"
                )
            }
        }
    }

    private fun dropBinding(updateState: Boolean, error: String?) {
        val hadBinding: Boolean
        synchronized(lock) {
            hadBinding = binding || service != null
            binding = false
            service = null
        }
        if (hadBinding) {
            runCatching { Shizuku.unbindUserService(serviceArgs, serviceConnection, true) }
        }
        if (updateState) {
            _state.update {
                it.copy(
                    serviceConnected = false,
                    serviceConnecting = false,
                    lastError = error ?: it.lastError
                )
            }
        }
    }

    private fun onRemoteLost(message: String) {
        synchronized(lock) {
            binding = false
            service = null
        }
        _state.update {
            it.copy(
                serviceConnected = false,
                serviceConnecting = false,
                lastError = message
            )
        }
    }

    private fun handleBinderDead() {
        synchronized(lock) {
            binding = false
            service = null
        }
        _state.update {
            ShizukuState(
                binderAlive = false,
                permissionGranted = false,
                serviceConnected = false,
                serviceConnecting = false,
                version = null,
                lastError = null
            )
        }
    }

    private fun onCallFailed(error: Throwable) {
        synchronized(lock) {
            binding = false
            service = null
        }
        _state.update {
            it.copy(
                serviceConnected = false,
                serviceConnecting = false,
                lastError = "Privileged call failed: ${error.message ?: error.javaClass.simpleName}"
            )
        }
        mainHandler.postDelayed({ refresh() }, REBIND_DELAY_MS)
    }

    /** Asks Shizuku for permission. Returns false when the binder is not running or the call fails. */
    fun requestPermission(): Boolean {
        return runCatching {
            if (!Shizuku.pingBinder()) {
                refresh()
                return false
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                refresh()
                return true
            }
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
            true
        }.getOrElse { error ->
            _state.update {
                it.copy(lastError = "Permission request failed: ${error.message ?: error.javaClass.simpleName}")
            }
            false
        }
    }

    fun isShizukuInstalled(): Boolean =
        InstalledAppLoader.isPackageInstalled(appContext.packageManager, InstalledAppLoader.SHIZUKU_PACKAGE)

    /** Opens the Shizuku app when installed, otherwise its setup guide. */
    fun openShizukuOrSetup() {
        val launchIntent = appContext.packageManager.getLaunchIntentForPackage(InstalledAppLoader.SHIZUKU_PACKAGE)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { appContext.startActivity(launchIntent) }.isSuccess) return
        }
        val guide = Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/guide/setup/"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { appContext.startActivity(guide) }
    }

    /**
     * Runs one synchronous AIDL call on the IO dispatcher. Every privileged operation goes through
     * this method so the UI and accessibility service never touch the shell directly.
     */
    suspend fun <T> withService(block: (IUltimateFreezeService) -> T): Result<T> = withContext(Dispatchers.IO) {
        val remote = synchronized(lock) { service }
            ?: return@withContext Result.failure(
                IllegalStateException("Shizuku UserService is not connected")
            )
        try {
            Result.success(block(remote))
        } catch (error: Throwable) {
            mainHandler.post { onCallFailed(error) }
            Result.failure(error)
        }
    }

    private companion object {
        const val TAG = "UltimateFreeze/Shizuku"
        const val PERMISSION_REQUEST_CODE = 4201
        const val REBIND_DELAY_MS = 800L
    }
}
