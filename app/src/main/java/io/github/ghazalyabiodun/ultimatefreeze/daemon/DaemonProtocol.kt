package io.github.ghazalyabiodun.ultimatefreeze.daemon

import io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppConfig
import io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppConfigCodec
import org.json.JSONArray
import org.json.JSONObject

data class DaemonSnapshot(
    val configs: Map<String, ManagedAppConfig>,
    val pendingRestores: Set<String>
)

/**
 * Pure JSON protocol shared by the app process (local IPC client) and the privileged daemon
 * inside UltimateFreezeUserService. It deliberately has no AndroidX / Compose dependencies so
 * the privileged process only loads a tiny set of classes.
 */
object DaemonProtocol {
    // The privileged UserService runs under Shizuku's shell UID (2000), which cannot read
    // app-private storage, so the snapshot lives in shell-writable /data/local/tmp.
    const val CONFIG_PATH = "/data/local/tmp/ultimate_freeze_daemon.json"

    const val TYPE_AUTH = "auth"
    const val TYPE_SYNC = "sync"
    const val TYPE_FOREGROUND = "foreground"
    const val TYPE_PING = "ping"

    fun authMessage(token: String): String = JSONObject()
        .put("type", TYPE_AUTH)
        .put("token", token)
        .toString()

    fun syncMessage(
        configs: Map<String, ManagedAppConfig>,
        pendingRestores: Set<String>
    ): String = JSONObject()
        .put("type", TYPE_SYNC)
        .put("configs", JSONArray(ManagedAppConfigCodec.encodeConfigs(configs)))
        .put("pendingRestores", JSONArray(ManagedAppConfigCodec.encodeStringSet(pendingRestores)))
        .toString()

    fun foregroundMessage(packageName: String): String = JSONObject()
        .put("type", TYPE_FOREGROUND)
        .put("package", packageName)
        .toString()

    fun pingMessage(): String = JSONObject()
        .put("type", TYPE_PING)
        .toString()

    fun parseSnapshot(json: JSONObject): DaemonSnapshot {
        val configs = when (val raw = json.opt("configs")) {
            is JSONArray -> ManagedAppConfigCodec.decodeConfigs(raw.toString())
            is String -> ManagedAppConfigCodec.decodeConfigs(raw)
            else -> emptyMap()
        }
        val pending = when (val raw = json.opt("pendingRestores")) {
            is JSONArray -> ManagedAppConfigCodec.decodeStringSet(raw.toString())
            is String -> ManagedAppConfigCodec.decodeStringSet(raw)
            else -> emptySet()
        }
        return DaemonSnapshot(configs = configs, pendingRestores = pending)
    }

    fun encodeSnapshotJson(
        snapshot: DaemonSnapshot,
        updatedAt: Long = System.currentTimeMillis()
    ): String = JSONObject()
        .put("version", 1)
        .put("updatedAt", updatedAt)
        .put("configs", JSONArray(ManagedAppConfigCodec.encodeConfigs(snapshot.configs)))
        .put("pendingRestores", JSONArray(ManagedAppConfigCodec.encodeStringSet(snapshot.pendingRestores)))
        .toString()
}
