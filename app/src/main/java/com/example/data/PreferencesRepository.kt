package com.example.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.util.PerformanceMode
import com.example.util.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.kiraDataStore by preferencesDataStore(name = "kira_preferences")

data class UserPreferences(
    val performanceMode: PerformanceMode = PerformanceMode.AUTO,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val showDebugTimings: Boolean = false,
)

class PreferencesRepository(private val context: Context) {
    private val keyPerformance = stringPreferencesKey("performance_mode")
    private val keyTheme = stringPreferencesKey("theme_mode")
    private val keyShowDebugTimings = booleanPreferencesKey("show_debug_timings")

    val preferences: Flow<UserPreferences> = context.kiraDataStore.data.map { prefs ->
        UserPreferences(
            performanceMode = PerformanceMode.fromStored(prefs[keyPerformance]),
            themeMode = ThemeMode.fromStored(prefs[keyTheme]),
            showDebugTimings = prefs[keyShowDebugTimings] ?: false,
        )
    }

    suspend fun setPerformanceMode(mode: PerformanceMode) {
        context.kiraDataStore.edit { prefs ->
            prefs[keyPerformance] = mode.name
        }
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.kiraDataStore.edit { prefs ->
            prefs[keyTheme] = mode.name
        }
    }

    suspend fun setShowDebugTimings(enabled: Boolean) {
        context.kiraDataStore.edit { prefs ->
            prefs[keyShowDebugTimings] = enabled
        }
    }
}
