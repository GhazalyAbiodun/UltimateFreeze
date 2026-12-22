package io.github.ghazalyabiodun.ultimatefreeze.daemon

import android.content.Context
import io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppConfig
import io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppRepository
import io.github.ghazalyabiodun.ultimatefreeze.shizuku.ShizukuManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * App-process side of the loopback IPC channel to the privileged daemon.
 *
 * It continuously pushes the reactive repository snapshot (managed apps, grace timers, layer
 * toggles, disabled components) to the daemon, which persists it to a JSON file on disk. It also
 * mirrors resolved foreground packages so the daemon can take over pending grace timers if the
 * app process is killed. No polling is performed while the loopback socket is healthy.
 */
class DaemonIpcClient(
    context: Context,
    private val repository: ManagedAppRepository,
    private val shizukuManager: ShizukuManager,
    private val scope: CoroutineScope,
    private val foregroundProvider: () -> String?
) {
    private val appContext = context.applicationContext
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeLock = Any()

    @Volatile
    private var started = false

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var writer: BufferedWriter? = null

    @Volatile
    private var connectJob: Job? = null

    @Volatile
    private var latestConfigs: Map<String, ManagedAppConfig> = emptyMap()

    @Volatile
    private var latestPending: Set<String> = emptySet()

    @Volatile
    private var latestForeground: String? = null

    fun start() {
        if (started) return
        started = true

        scope.launch {
            combine(repository.configs, repository.pendingRestores) { configs, pending ->
                configs to pending
            }.collect { (configs, pending) ->
                latestConfigs = configs
                latestPending = pending
                sendSync()
            }
        }

        scope.launch {
            shizukuManager.state
                .map { it.serviceConnected }
                .distinctUntilChanged()
                .collect { connected ->
                    if (connected) onServiceConnected() else onServiceDisconnected()
                }
        }
    }

    /** Mirrors a resolved foreground transition to the daemon's failover timer state. */
    fun notifyForeground(packageName: String) {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return
        latestForeground = pkg
        writeLine(DaemonProtocol.foregroundMessage(pkg))
    }

    private fun onServiceConnected() {
        connectJob?.cancel()
        connectJob = null
        shutdownConnection()
        ioScope.launch { applySelfProtection() }
        connectJob = ioScope.launch {
            while (isActive && shizukuManager.state.value.serviceConnected) {
                val session = openSession()
                if (session == null) {
                    delay(RECONNECT_DELAY_MS)
                    continue
                }
                try {
                    readReplies(session.socket, session.reader)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Connection dropped: retry while the UserService is still connected.
                } finally {
                    closeLocal(session.socket)
                    shizukuManager.markDaemonStatus(running = false, connected = false, pid = null)
                }
                if (!isActive) break
                delay(RECONNECT_DELAY_MS)
            }
        }
    }

    private fun onServiceDisconnected() {
        connectJob?.cancel()
        connectJob = null
        shutdownConnection()
        shizukuManager.markDaemonStatus(running = false, connected = false, pid = null)
        shizukuManager.markSelfProtected(false, null)
    }

    private suspend fun applySelfProtection() {
        val result = shizukuManager.withService { service ->
            service.applySelfProtection(appContext.packageName)
        }
        val raw = result.getOrNull()
        val json = raw?.let { runCatching { JSONObject(it) }.getOrNull() }
        val ok = json?.optBoolean("ok", false) == true
        val detail = json?.optJSONArray("errors")?.optString(0)?.takeIf { it.isNotBlank() }
        shizukuManager.markSelfProtected(ok, detail)
    }

    private suspend fun openSession(): Session? {
        val infoRaw = shizukuManager.withService { service -> service.daemonInfo() }.getOrNull()
            ?: return null
        val info = runCatching { JSONObject(infoRaw) }.getOrNull() ?: return null
        val port = info.optInt("port", -1)
        val token = info.optString("token")
        val pid = info.optInt("pid", -1).takeIf { it > 0 }
        if (port <= 0 || token.isBlank()) {
            shizukuManager.markDaemonStatus(running = false, connected = false, pid = null)
            return null
        }

        var newSocket: Socket? = null
        return try {
            val sock = Socket()
            sock.tcpNoDelay = true
            sock.connect(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), CONNECT_TIMEOUT_MS)
            newSocket = sock
            val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
            val out = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))

            writeLine(out, DaemonProtocol.authMessage(token))
            val ackLine = reader.readLine() ?: throw IOException("Daemon closed the auth connection")
            val ack = runCatching { JSONObject(ackLine) }.getOrNull()
            if (ack?.optBoolean("ok") != true) throw IOException("Daemon rejected IPC auth")

            val snapshot = repository.snapshot()
            latestConfigs = snapshot.first
            latestPending = snapshot.second
            val foreground = foregroundProvider() ?: latestForeground

            synchronized(writeLock) {
                socket = sock
                writer = out
                writeLine(
                    out,
                    DaemonProtocol.syncMessage(latestConfigs, latestPending)
                )
                if (!foreground.isNullOrBlank()) {
                    writeLine(out, DaemonProtocol.foregroundMessage(foreground))
                }
            }
            shizukuManager.markDaemonStatus(running = true, connected = true, pid = pid)
            Session(sock, reader)
        } catch (_: Exception) {
            runCatching { newSocket?.close() }
            shizukuManager.markDaemonStatus(running = false, connected = false, pid = null)
            null
        }
    }

    private fun readReplies(sock: Socket, reader: BufferedReader) {
        while (!sock.isClosed) {
            val line = reader.readLine() ?: return
            if (line.isBlank()) continue
            // Replies are intentionally small acknowledgements; nothing to store in the UI here.
        }
    }

    private fun sendSync() {
        val line = DaemonProtocol.syncMessage(latestConfigs, latestPending)
        writeLine(line)
    }

    private fun writeLine(message: String) {
        val current = writer ?: return
        writeLine(current, message)
    }

    private fun writeLine(out: BufferedWriter, message: String): Boolean {
        return synchronized(writeLock) {
            try {
                out.write(message)
                out.newLine()
                out.flush()
                true
            } catch (_: Exception) {
                false
            }
        }
    }

    private fun shutdownConnection() {
        val currentSocket = socket
        socket = null
        writer = null
        runCatching { currentSocket?.close() }
    }

    private fun closeLocal(sock: Socket) {
        synchronized(writeLock) {
            if (socket === sock) {
                socket = null
                writer = null
            }
        }
        runCatching { sock.close() }
    }

    private data class Session(val socket: Socket, val reader: BufferedReader)

    private companion object {
        const val CONNECT_TIMEOUT_MS = 2_000
        const val RECONNECT_DELAY_MS = 1_500L
    }
}
