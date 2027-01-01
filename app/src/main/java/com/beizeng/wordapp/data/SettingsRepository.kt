package com.beizeng.wordapp.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.beizeng.wordapp.model.AppSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "beizeng_settings")

class SettingsRepository(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private val keySettingsJson = stringPreferencesKey("settings_json")
    private val keySeeded = booleanPreferencesKey("starter_seeded_v1")

    val settingsFlow: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        val raw = prefs[keySettingsJson]
        if (raw.isNullOrBlank()) {
            AppSettings()
        } else {
            runCatching { json.decodeFromString<AppSettings>(raw) }.getOrDefault(AppSettings())
        }
    }

    suspend fun getSettings(): AppSettings = settingsFlow.first()

    suspend fun updateSettings(transform: (AppSettings) -> AppSettings): AppSettings {
        var updated = AppSettings()
        context.dataStore.edit { prefs ->
            val current = prefs[keySettingsJson]
                ?.let { runCatching { json.decodeFromString<AppSettings>(it) }.getOrNull() }
                ?: AppSettings()
            updated = transform(current)
            prefs[keySettingsJson] = json.encodeToString(updated)
        }
        return updated
    }

    suspend fun replaceSettings(settings: AppSettings) {
        context.dataStore.edit { prefs ->
            prefs[keySettingsJson] = json.encodeToString(settings)
            prefs[keySeeded] = true
        }
    }

    suspend fun isStarterSeeded(): Boolean =
        context.dataStore.data.first()[keySeeded] == true

    suspend fun markStarterSeeded() {
        context.dataStore.edit { prefs -> prefs[keySeeded] = true }
    }
}
