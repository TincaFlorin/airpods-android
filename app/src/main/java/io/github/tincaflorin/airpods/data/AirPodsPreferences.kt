package io.github.tincaflorin.airpods.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import io.github.tincaflorin.airpods.protocol.AapProtocol.AirPodsModel
import io.github.tincaflorin.airpods.protocol.AapProtocol.ListeningMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.airPodsDataStore by preferencesDataStore(name = "airpods_prefs")

/**
 * Jetpack DataStore persistence for per-MAC listening mode, selected device, and toggles.
 */
class AirPodsPreferences(private val context: Context) {
    private val selectedMacKey = stringPreferencesKey("selected_mac")
    private val autoPauseKey = booleanPreferencesKey("auto_pause")
    private val lowBatteryAlertsKey = booleanPreferencesKey("low_battery_alerts")

    private fun modeKey(mac: String) =
        stringPreferencesKey("mode_${mac.uppercase().replace(":", "_")}")

    private fun modelKey(mac: String) =
        stringPreferencesKey("model_${mac.uppercase().replace(":", "_")}")

    val selectedMac: Flow<String?> = context.airPodsDataStore.data.map { it[selectedMacKey] }
    val autoPauseEnabled: Flow<Boolean> =
        context.airPodsDataStore.data.map { it[autoPauseKey] ?: true }
    val lowBatteryAlertsEnabled: Flow<Boolean> =
        context.airPodsDataStore.data.map { it[lowBatteryAlertsKey] ?: true }

    suspend fun getSavedMode(mac: String): ListeningMode? {
        if (mac.isBlank()) return null
        val label = context.airPodsDataStore.data.first()[modeKey(mac)]
        return ListeningMode.fromLabel(label)
    }

    suspend fun saveMode(mac: String, mode: ListeningMode) {
        if (mac.isBlank()) return
        context.airPodsDataStore.edit { prefs ->
            prefs[modeKey(mac)] = mode.label
        }
    }

    suspend fun getSavedModel(mac: String): AirPodsModel? {
        if (mac.isBlank()) return null
        val name = context.airPodsDataStore.data.first()[modelKey(mac)]
        return AirPodsModel.fromName(name)
    }

    suspend fun saveModel(mac: String, model: AirPodsModel) {
        if (mac.isBlank() || model == AirPodsModel.UNKNOWN) return
        context.airPodsDataStore.edit { prefs ->
            prefs[modelKey(mac)] = model.name
        }
    }

    suspend fun setSelectedMac(mac: String) {
        context.airPodsDataStore.edit { prefs ->
            prefs[selectedMacKey] = mac
        }
    }

    suspend fun setAutoPauseEnabled(enabled: Boolean) {
        context.airPodsDataStore.edit { prefs ->
            prefs[autoPauseKey] = enabled
        }
    }

    suspend fun setLowBatteryAlertsEnabled(enabled: Boolean) {
        context.airPodsDataStore.edit { prefs ->
            prefs[lowBatteryAlertsKey] = enabled
        }
    }
}
