package dev.verdant.core.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Launcher settings in Preferences DataStore, stored as one JSON document so new settings only
 * need a default value. Unreadable or corrupt data falls back to defaults instead of crashing.
 */
@Singleton
class SettingsRepository @Inject constructor(private val store: DataStore<Preferences>) {
    private val key = stringPreferencesKey("launcher_settings_v1")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }

    val settings: Flow<LauncherSettings> = store.data
        .catch { e -> if (e is IOException) emit(androidx.datastore.preferences.core.emptyPreferences()) else throw e }
        .map { prefs -> decode(prefs[key]) }
        .distinctUntilChanged()

    suspend fun current(): LauncherSettings = settings.first()

    suspend fun update(transform: (LauncherSettings) -> LauncherSettings) {
        store.edit { prefs -> prefs[key] = json.encodeToString(LauncherSettings.serializer(), transform(decode(prefs[key]))) }
    }

    private fun decode(raw: String?): LauncherSettings =
        raw?.let { runCatching { json.decodeFromString(LauncherSettings.serializer(), it) }.getOrNull() } ?: LauncherSettings()
}
