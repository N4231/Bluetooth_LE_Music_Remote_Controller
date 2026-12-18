package com.n4231.bluetoothlemusicremotecontroller.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.pocketTuneDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "pocket_tune_settings"
)

enum class AppRole {
    CONTROLLER,
    RECEIVER;

    companion object {
        fun fromString(raw: String?): AppRole {
            return entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: CONTROLLER
        }
    }
}

data class SettingsSnapshot(
    val role: AppRole = AppRole.CONTROLLER,
    val lastConnectedMac: String = "",
    val lastConnectedName: String = "",
    val autoConnect: Boolean = true,
    val receiverServiceEnabled: Boolean = true,
    val autoStartOnBoot: Boolean = true,
    val onboardingCompleted: Boolean = false
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val APP_ROLE = stringPreferencesKey("app_role")
        val LAST_CONNECTED_MAC = stringPreferencesKey("last_connected_mac")
        val LAST_CONNECTED_NAME = stringPreferencesKey("last_connected_name")
        val AUTO_CONNECT = booleanPreferencesKey("auto_connect")
        val RECEIVER_SERVICE_ENABLED = booleanPreferencesKey("receiver_service_enabled")
        val AUTO_START_ON_BOOT = booleanPreferencesKey("auto_start_on_boot")
        val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
    }

    val settingsFlow: Flow<SettingsSnapshot> = context.pocketTuneDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            SettingsSnapshot(
                role = AppRole.fromString(prefs[Keys.APP_ROLE]),
                lastConnectedMac = prefs[Keys.LAST_CONNECTED_MAC] ?: "",
                lastConnectedName = prefs[Keys.LAST_CONNECTED_NAME] ?: "",
                autoConnect = prefs[Keys.AUTO_CONNECT] ?: true,
                receiverServiceEnabled = prefs[Keys.RECEIVER_SERVICE_ENABLED] ?: true,
                autoStartOnBoot = prefs[Keys.AUTO_START_ON_BOOT] ?: true,
                onboardingCompleted = prefs[Keys.ONBOARDING_COMPLETED] ?: false
            )
        }

    suspend fun getSnapshot(): SettingsSnapshot = settingsFlow.first()

    suspend fun setRole(role: AppRole) {
        context.pocketTuneDataStore.edit { prefs ->
            prefs[Keys.APP_ROLE] = role.name
        }
    }

    suspend fun setLastConnectedDevice(mac: String, name: String) {
        context.pocketTuneDataStore.edit { prefs ->
            prefs[Keys.LAST_CONNECTED_MAC] = mac
            if (name.isNotBlank()) {
                prefs[Keys.LAST_CONNECTED_NAME] = name
            }
        }
    }

    suspend fun clearLastConnectedDevice() {
        context.pocketTuneDataStore.edit { prefs ->
            prefs[Keys.LAST_CONNECTED_MAC] = ""
            prefs[Keys.LAST_CONNECTED_NAME] = ""
        }
    }

    suspend fun setAutoConnect(enabled: Boolean) {
        context.pocketTuneDataStore.edit { prefs ->
            prefs[Keys.AUTO_CONNECT] = enabled
        }
    }

    suspend fun setReceiverServiceEnabled(enabled: Boolean) {
        context.pocketTuneDataStore.edit { prefs ->
            prefs[Keys.RECEIVER_SERVICE_ENABLED] = enabled
        }
    }

    suspend fun setAutoStartOnBoot(enabled: Boolean) {
        context.pocketTuneDataStore.edit { prefs ->
            prefs[Keys.AUTO_START_ON_BOOT] = enabled
        }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.pocketTuneDataStore.edit { prefs ->
            prefs[Keys.ONBOARDING_COMPLETED] = completed
        }
    }
}
