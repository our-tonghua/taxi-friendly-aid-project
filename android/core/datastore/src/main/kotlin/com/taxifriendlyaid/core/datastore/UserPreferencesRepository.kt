package com.taxifriendlyaid.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.taxifriendlyaid.core.model.ThemeMode
import com.taxifriendlyaid.core.model.UserPreferences
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/** Settings the user controls on this device. They are not synced to the backend. */
interface UserPreferencesRepository {
    val userPreferences: Flow<UserPreferences>

    suspend fun setThemeMode(themeMode: ThemeMode)
}

internal class DataStoreUserPreferencesRepository @Inject constructor(private val dataStore: DataStore<Preferences>) :
    UserPreferencesRepository {
    override val userPreferences: Flow<UserPreferences> =
        dataStore.data
            .catch { exception ->
                // An unreadable file must not block the app from starting: fall back to defaults.
                if (exception is IOException) emit(emptyPreferences()) else throw exception
            }
            .map { preferences ->
                UserPreferences(themeMode = ThemeMode.fromStorageKey(preferences[THEME_MODE]))
            }

    override suspend fun setThemeMode(themeMode: ThemeMode) {
        dataStore.edit { preferences -> preferences[THEME_MODE] = themeMode.storageKey }
    }

    private companion object {
        val THEME_MODE = stringPreferencesKey("theme_mode")
    }
}
