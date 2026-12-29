package io.github.ghazalyabiodun.ultimatefreeze.system

import android.app.ActivityManager
import android.content.Context
import io.github.ghazalyabiodun.ultimatefreeze.shizuku.ShizukuManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Fetches a live memory/process snapshot through the privileged Shizuku UserService. */
class SystemStatsLoader(
    context: Context,
    private val shizuku: ShizukuManager
) {
    private val appContext = context.applicationContext

    suspend fun load(): Result<SystemSnapshot> {
        val state = shizuku.state.value
        if (!state.binderAlive) {
            return Result.failure(
                IllegalStateException("Shizuku is not running. Start Shizuku to read live memory stats.")
            )
        }
        if (!state.permissionGranted) {
            return Result.failure(
                IllegalStateException("Shizuku permission is needed to read live memory stats.")
            )
        }
        val response = shizuku.withService { service -> service.systemSnapshot() }
        val rawResponse = response.getOrElse { error -> return Result.failure(error) }
        val envelope = runCatching { JSONObject(rawResponse) }.getOrNull()
            ?: return Result.failure(IllegalStateException("Privileged service returned unreadable memory data"))
        if (!envelope.optBoolean("ok", false)) {
            val errors = envelope.optJSONArray("errors")
            val message = envelope.optString("error").trim().takeIf { it.isNotEmpty() }
                ?: errors?.optString(0)?.trim()?.takeIf { it.isNotEmpty() }
                ?: "Could not read memory stats from the privileged service"
            return Result.failure(IllegalStateException(message))
        }
        val raw = envelope.optString("raw")
        return withContext(Dispatchers.Default) {
            val snapshot = runCatching { SystemStatsParser.parse(raw) }.getOrNull()
                ?: return@withContext Result.failure(
                    IllegalStateException("Could not parse the system memory report")
                )
            Result.success(
                snapshot.copy(
                    androidMemory = readAndroidMemoryInfo(),
                    capturedAt = System.currentTimeMillis()
                )
            )
        }
    }

    private fun readAndroidMemoryInfo(): AndroidMemoryInfo {
        val manager = appContext.getSystemService(ActivityManager::class.java) ?: return AndroidMemoryInfo()
        val info = ActivityManager.MemoryInfo()
        return runCatching {
            manager.getMemoryInfo(info)
            AndroidMemoryInfo(
                totalKb = info.totalMem / 1024L,
                availableKb = info.availMem / 1024L,
                lowMemoryThresholdKb = info.threshold / 1024L,
                lowMemory = info.lowMemory
            )
        }.getOrDefault(AndroidMemoryInfo())
    }
}
