package com.example.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.AppSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "autoreply_settings"
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val IS_ENABLED = booleanPreferencesKey("is_enabled")
        val GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
        val GEMINI_MODEL = stringPreferencesKey("gemini_model")
        val CUSTOM_INSTRUCTION = stringPreferencesKey("custom_instruction")
        val REPLY_DELAY_SECONDS = intPreferencesKey("reply_delay_seconds")
        val COOLDOWN_MINUTES = intPreferencesKey("cooldown_minutes")
    }

    val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data
        .catch { exception ->
            if (exception is IOException) {
                emit(emptyPreferences())
            } else {
                throw exception
            }
        }
        .map { prefs ->
            AppSettings(
                isEnabled = prefs[Keys.IS_ENABLED] ?: false,
                geminiApiKey = prefs[Keys.GEMINI_API_KEY] ?: "",
                geminiModel = prefs[Keys.GEMINI_MODEL]
                    ?.takeIf { it.isNotBlank() }
                    ?: AppSettings.DEFAULT_MODEL,
                customInstruction = prefs[Keys.CUSTOM_INSTRUCTION]
                    ?.takeIf { it.isNotBlank() }
                    ?: AppSettings.DEFAULT_INSTRUCTION,
                replyDelaySeconds = (prefs[Keys.REPLY_DELAY_SECONDS]
                    ?: AppSettings.DEFAULT_REPLY_DELAY_SECONDS).coerceIn(0, 30),
                cooldownMinutes = (prefs[Keys.COOLDOWN_MINUTES]
                    ?: AppSettings.DEFAULT_COOLDOWN_MINUTES).coerceIn(1, 120)
            )
        }

    suspend fun getCurrentSettings(): AppSettings = settingsFlow.first()

    suspend fun setEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.IS_ENABLED] = enabled
        }
    }

    suspend fun saveSettings(
        apiKey: String,
        model: String,
        instruction: String,
        replyDelaySeconds: Int,
        cooldownMinutes: Int
    ) {
        context.settingsDataStore.edit { prefs ->
            prefs[Keys.GEMINI_API_KEY] = apiKey.trim()
            prefs[Keys.GEMINI_MODEL] = model.trim().ifBlank { AppSettings.DEFAULT_MODEL }
            prefs[Keys.CUSTOM_INSTRUCTION] =
                instruction.trim().ifBlank { AppSettings.DEFAULT_INSTRUCTION }
            prefs[Keys.REPLY_DELAY_SECONDS] = replyDelaySeconds.coerceIn(0, 30)
            prefs[Keys.COOLDOWN_MINUTES] = cooldownMinutes.coerceIn(1, 120)
        }
    }
}
