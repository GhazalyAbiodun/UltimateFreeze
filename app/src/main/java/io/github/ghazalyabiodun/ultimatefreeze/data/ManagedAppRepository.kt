package io.github.ghazalyabiodun.ultimatefreeze.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.ultimateFreezeDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "ultimate_freeze"
)

/**
 * Lightweight single-file persistence for per-app configuration and in-flight restores.
 * Writes are atomic and serialized by DataStore.
 */
class ManagedAppRepository(context: Context) {
    private val dataStore = context.applicationContext.ultimateFreezeDataStore

    private val safeData: Flow<Preferences> = dataStore.data.catch { error ->
        if (error is IOException) emit(emptyPreferences()) else throw error
    }

    val configs: Flow<Map<String, ManagedAppConfig>> = safeData
        .map { preferences -> ManagedAppConfigCodec.decodeConfigs(preferences[KEY_CONFIGS]) }
        .distinctUntilChanged()

    val pendingRestores: Flow<Set<String>> = safeData
        .map { preferences -> ManagedAppConfigCodec.decodeStringSet(preferences[KEY_PENDING_RESTORES]) }
        .distinctUntilChanged()

    suspend fun snapshot(): Pair<Map<String, ManagedAppConfig>, Set<String>> {
        val preferences = safeData.first()
        return ManagedAppConfigCodec.decodeConfigs(preferences[KEY_CONFIGS]) to
            ManagedAppConfigCodec.decodeStringSet(preferences[KEY_PENDING_RESTORES])
    }

    suspend fun config(packageName: String): ManagedAppConfig? = configs.first()[packageName]

    /**
     * Inserts or replaces an app's configuration. When [config] is enabled, any pending restore
     * marker for that package is cleared, because the newest user intent is to keep it managed.
     */
    suspend fun upsert(config: ManagedAppConfig): ManagedAppConfig {
        var stored = config
        dataStore.edit { preferences ->
            val map = ManagedAppConfigCodec.decodeConfigs(preferences[KEY_CONFIGS]).toMutableMap()
            val pending = ManagedAppConfigCodec.decodeStringSet(preferences[KEY_PENDING_RESTORES]).toMutableSet()
            if (config.enabled) pending.remove(config.packageName)
            map[config.packageName] = config
            stored = config
            preferences[KEY_CONFIGS] = ManagedAppConfigCodec.encodeConfigs(map)
            preferences[KEY_PENDING_RESTORES] = ManagedAppConfigCodec.encodeStringSet(pending)
        }
        return stored
    }

    /** Marks an app as turned off and records that all privileged restrictions still need restoring. */
    suspend fun markDisabledPendingRestore(packageName: String): ManagedAppConfig {
        var stored = ManagedAppConfig(packageName = packageName, enabled = false)
        dataStore.edit { preferences ->
            val map = ManagedAppConfigCodec.decodeConfigs(preferences[KEY_CONFIGS]).toMutableMap()
            val pending = ManagedAppConfigCodec.decodeStringSet(preferences[KEY_PENDING_RESTORES]).toMutableSet()
            val updated = (map[packageName] ?: ManagedAppConfig(packageName = packageName))
                .copy(enabled = false)
            map[packageName] = updated
            pending.add(packageName)
            stored = updated
            preferences[KEY_CONFIGS] = ManagedAppConfigCodec.encodeConfigs(map)
            preferences[KEY_PENDING_RESTORES] = ManagedAppConfigCodec.encodeStringSet(pending)
        }
        return stored
    }

    /** Removes configuration entirely after restoration completed. */
    suspend fun remove(packageName: String) {
        dataStore.edit { preferences ->
            val map = ManagedAppConfigCodec.decodeConfigs(preferences[KEY_CONFIGS]).toMutableMap()
            val pending = ManagedAppConfigCodec.decodeStringSet(preferences[KEY_PENDING_RESTORES]).toMutableSet()
            map.remove(packageName)
            pending.remove(packageName)
            preferences[KEY_CONFIGS] = ManagedAppConfigCodec.encodeConfigs(map)
            preferences[KEY_PENDING_RESTORES] = ManagedAppConfigCodec.encodeStringSet(pending)
        }
    }

    suspend fun clearPendingRestore(packageName: String) {
        dataStore.edit { preferences ->
            val pending = ManagedAppConfigCodec.decodeStringSet(preferences[KEY_PENDING_RESTORES]).toMutableSet()
            if (pending.remove(packageName)) {
                preferences[KEY_PENDING_RESTORES] = ManagedAppConfigCodec.encodeStringSet(pending)
            }
        }
    }

    private companion object {
        val KEY_CONFIGS = stringPreferencesKey("managed_apps_v1")
        val KEY_PENDING_RESTORES = stringPreferencesKey("pending_restores_v1")
    }
}
