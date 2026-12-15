package com.presentercast.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.presenterCastSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "presentercast_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

/**
 * Reactive settings store backed by Jetpack DataStore Preferences.
 * Serializes [AppSettings] as JSON and enforces [AppSettings.clamped] on every read and write.
 */
class SettingsRepository(
    private val dataStore: DataStore<Preferences>
) {
    val settings: Flow<AppSettings> = dataStore.data
        .catch { error ->
            if (error is IOException) {
                emit(emptyPreferences())
            } else {
                throw error
            }
        }
        .map { prefs -> decodeOrDefault(prefs[SETTINGS_JSON_KEY]).clamped() }
        .distinctUntilChanged()

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        dataStore.edit { prefs ->
            val current = decodeOrDefault(prefs[SETTINGS_JSON_KEY]).clamped()
            val updated = transform(current).clamped()
            prefs[SETTINGS_JSON_KEY] = json.encodeToString(updated)
        }
    }

    private fun decodeOrDefault(rawJson: String?): AppSettings {
        if (rawJson.isNullOrBlank()) return AppSettings()
        return try {
            json.decodeFromString<AppSettings>(rawJson)
        } catch (_: SerializationException) {
            AppSettings()
        } catch (_: IllegalArgumentException) {
            AppSettings()
        }
    }

    companion object {
        private val SETTINGS_JSON_KEY = stringPreferencesKey("app_settings_json")

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun createForContext(context: Context): SettingsRepository =
            SettingsRepository(context.applicationContext.presenterCastSettingsDataStore)

        fun createForFile(file: File, scope: CoroutineScope): SettingsRepository {
            val store = PreferenceDataStoreFactory.create(
                corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
                scope = scope,
                produceFile = { file }
            )
            return SettingsRepository(store)
        }
    }
}
