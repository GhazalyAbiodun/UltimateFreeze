package io.github.ghazalyabiodun.ultimatefreeze.engine

import android.content.Context
import io.github.ghazalyabiodun.ultimatefreeze.data.InstalledAppLoader
import io.github.ghazalyabiodun.ultimatefreeze.data.ManagedAppConfig
import io.github.ghazalyabiodun.ultimatefreeze.shizuku.IUltimateFreezeService
import io.github.ghazalyabiodun.ultimatefreeze.shizuku.PrivilegedCommandPolicy
import io.github.ghazalyabiodun.ultimatefreeze.shizuku.ShizukuManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class LockdownOutcome(
    val invoked: Boolean = false,
    val forceStopped: Boolean = false,
    val restricted: Boolean = false,
    val disabledComponents: Set<String> = emptySet(),
    /** Every wake component candidate submitted on this exit, saved for the next exit. */
    val wakeComponents: Set<String> = emptySet(),
    val errors: List<String> = emptyList(),
    val failure: String? = null
) {
    val applied: Boolean get() = invoked && forceStopped
}

data class ComponentToggleOutcome(
    val invoked: Boolean = false,
    val ok: Boolean = false,
    val enabledOrDisabledComponents: Set<String> = emptySet(),
    val errors: List<String> = emptyList(),
    val failure: String? = null
)

data class RestrictionOutcome(
    val invoked: Boolean = false,
    val ok: Boolean = false,
    val errors: List<String> = emptyList(),
    val failure: String? = null
)

/**
 * Translates [ManagedAppConfig] into privileged UserService calls and parses the structured
 * results. All commands execute inside the Shizuku UserService's persistent shell.
 */
class LockdownEngine(
    context: Context,
    private val shizuku: ShizukuManager,
    private val scanner: WakeComponentScanner
) {
    private val appContext = context.applicationContext

    suspend fun applyLockdown(
        config: ManagedAppConfig,
        knownDisabled: Set<String> = config.disabledComponents
    ): LockdownOutcome {
        val packageName = config.packageName
        if (InstalledAppLoader.isProtectedPackage(appContext, packageName)) {
            return LockdownOutcome(failure = "Ultimate Freeze never locks down itself, Shizuku, or the Android framework")
        }

        val candidates = if (config.disableWakeComponents) {
            withContext(Dispatchers.IO) {
                val scannedOrKnown = LinkedHashSet<String>()
                // Re-submit previously disabled components so a reconnect cannot lose state tracking.
                knownDisabled.forEach { component ->
                    if (isPlausibleComponent(packageName, component)) scannedOrKnown += component
                }
                scanner.scan(packageName).forEach { component -> scannedOrKnown += component.name }
                scannedOrKnown
            }
        } else {
            emptySet()
        }

        val rawResult = shizuku.withService { service: IUltimateFreezeService ->
            service.applyLockdown(
                packageName,
                candidates.toTypedArray(),
                config.hardLockBackground,
                config.disableWakeComponents
            )
        }
        val raw = rawResult.getOrElse { error ->
            return LockdownOutcome(
                failure = error.message ?: "Privileged UserService is unavailable"
            )
        }
        return parseLockdown(raw, candidates)
    }

    suspend fun restoreApp(packageName: String, disabledComponents: Set<String>): ComponentToggleOutcome {
        val components = disabledComponents.filter { isPlausibleComponent(packageName, it) }.toTypedArray()
        val rawResult = shizuku.withService { service: IUltimateFreezeService ->
            service.restoreApp(packageName, components)
        }
        val raw = rawResult.getOrElse { error ->
            return ComponentToggleOutcome(failure = error.message ?: "Privileged UserService is unavailable")
        }
        return parseComponentToggle(raw)
    }

    suspend fun enableComponents(packageName: String, components: Set<String>): ComponentToggleOutcome {
        if (components.isEmpty()) {
            return ComponentToggleOutcome(invoked = true, ok = true)
        }
        val valid = components.filter { isPlausibleComponent(packageName, it) }.toTypedArray()
        val rawResult = shizuku.withService { service: IUltimateFreezeService ->
            service.enableComponents(packageName, valid)
        }
        val raw = rawResult.getOrElse { error ->
            return ComponentToggleOutcome(failure = error.message ?: "Privileged UserService is unavailable")
        }
        return parseComponentToggle(raw)
    }

    suspend fun restoreSystemRestrictions(packageName: String): RestrictionOutcome {
        val rawResult = shizuku.withService { service: IUltimateFreezeService ->
            service.restoreSystemRestrictions(packageName)
        }
        val raw = rawResult.getOrElse { error ->
            return RestrictionOutcome(failure = error.message ?: "Privileged UserService is unavailable")
        }
        return runCatching {
            val json = JSONObject(raw)
            RestrictionOutcome(
                invoked = true,
                ok = json.optBoolean("ok", false),
                errors = json.stringList("errors")
            )
        }.getOrElse { error ->
            RestrictionOutcome(invoked = true, failure = "Invalid response from UserService: ${error.message}")
        }
    }

    private fun parseLockdown(raw: String, wakeComponents: Set<String>): LockdownOutcome = runCatching {
        val json = JSONObject(raw)
        LockdownOutcome(
            invoked = true,
            forceStopped = json.optBoolean("forceStopped", false),
            restricted = json.optBoolean("restricted", false),
            disabledComponents = json.stringList("disabled").toSet(),
            wakeComponents = wakeComponents,
            errors = json.stringList("errors")
        )
    }.getOrElse { error ->
        LockdownOutcome(invoked = true, failure = "Invalid response from UserService: ${error.message}")
    }

    private fun parseComponentToggle(raw: String): ComponentToggleOutcome = runCatching {
        val json = JSONObject(raw)
        ComponentToggleOutcome(
            invoked = true,
            ok = json.optBoolean("ok", false),
            enabledOrDisabledComponents = json.stringList("enabled").toSet(),
            errors = json.stringList("errors")
        )
    }.getOrElse { error ->
        ComponentToggleOutcome(invoked = true, failure = "Invalid response from UserService: ${error.message}")
    }

    private fun isPlausibleComponent(packageName: String, component: String): Boolean {
        return PrivilegedCommandPolicy.isValidComponent(packageName, component)
    }

    private fun JSONObject.stringList(key: String): List<String> {
        val array: JSONArray = optJSONArray(key) ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val value = array.optString(index).trim()
                if (value.isNotEmpty()) add(value)
            }
        }
    }
}
