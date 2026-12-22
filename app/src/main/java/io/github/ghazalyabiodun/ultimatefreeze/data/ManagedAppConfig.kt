package io.github.ghazalyabiodun.ultimatefreeze.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Complete persisted configuration for one managed app.
 *
 * [disabledComponents] is the exact set of manifest components that Ultimate Freeze currently
 * disabled. It is updated after every privileged operation so a later "turn off" can restore
 * precisely those components. Activities are never added to this set.
 */
data class ManagedAppConfig(
    val packageName: String,
    val enabled: Boolean = false,
    val gracePeriodSeconds: Int = 0,
    val hardLockBackground: Boolean = true,
    val disableWakeComponents: Boolean = true,
    val keepComponentsDisabledWhileClosedOnly: Boolean = false,
    val disabledComponents: Set<String> = emptySet(),
    /**
     * Every wake-up receiver/service discovered for this package. Kept across open-window
     * re-enables so the same saved components are disabled again on every exit.
     */
    val wakeComponents: Set<String> = emptySet()
)

/** JSON codec kept separate from DataStore so it can be exercised by plain JVM tests. */
object ManagedAppConfigCodec {
    fun encodeConfigs(configs: Map<String, ManagedAppConfig>): String {
        val array = JSONArray()
        configs.values.sortedBy { it.packageName }.forEach { config ->
            array.put(
                JSONObject()
                    .put("packageName", config.packageName)
                    .put("enabled", config.enabled)
                    .put("gracePeriodSeconds", config.gracePeriodSeconds)
                    .put("hardLockBackground", config.hardLockBackground)
                    .put("disableWakeComponents", config.disableWakeComponents)
                    .put(
                        "keepComponentsDisabledWhileClosedOnly",
                        config.keepComponentsDisabledWhileClosedOnly
                    )
                    .put("disabledComponents", JSONArray(config.disabledComponents.sorted()))
                    .put("wakeComponents", JSONArray(config.wakeComponents.sorted()))
            )
        }
        return array.toString()
    }

    fun decodeConfigs(raw: String?): Map<String, ManagedAppConfig> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val array = JSONArray(raw)
            buildMap {
                for (index in 0 until array.length()) {
                    val obj = array.optJSONObject(index) ?: continue
                    val packageName = obj.optString("packageName").trim()
                    if (packageName.isEmpty()) continue
                    val components = obj.optJSONArray("disabledComponents")
                    val disabled = buildSet {
                        if (components != null) {
                            for (componentIndex in 0 until components.length()) {
                                val component = components.optString(componentIndex).trim()
                                if (component.isNotEmpty()) add(component)
                            }
                        }
                    }
                    val wakeArray = obj.optJSONArray("wakeComponents")
                    val wake = buildSet {
                        if (wakeArray != null) {
                            for (componentIndex in 0 until wakeArray.length()) {
                                val component = wakeArray.optString(componentIndex).trim()
                                if (component.isNotEmpty()) add(component)
                            }
                        }
                    }
                    put(
                        packageName,
                        ManagedAppConfig(
                            packageName = packageName,
                            enabled = obj.optBoolean("enabled", false),
                            gracePeriodSeconds = obj.optInt("gracePeriodSeconds", 0).coerceIn(0, MAX_GRACE_SECONDS),
                            hardLockBackground = obj.optBoolean("hardLockBackground", true),
                            disableWakeComponents = obj.optBoolean("disableWakeComponents", true),
                            keepComponentsDisabledWhileClosedOnly = obj.optBoolean(
                                "keepComponentsDisabledWhileClosedOnly",
                                false
                            ),
                            disabledComponents = disabled,
                            wakeComponents = wake
                        )
                    )
                }
            }
        }.getOrDefault(emptyMap())
    }

    fun encodeStringSet(values: Set<String>): String = JSONArray(values.sorted()).toString()

    fun decodeStringSet(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        return runCatching {
            val array = JSONArray(raw)
            buildSet {
                for (index in 0 until array.length()) {
                    val value = array.optString(index).trim()
                    if (value.isNotEmpty()) add(value)
                }
            }
        }.getOrDefault(emptySet())
    }

    const val MAX_GRACE_SECONDS = 86_400
}
