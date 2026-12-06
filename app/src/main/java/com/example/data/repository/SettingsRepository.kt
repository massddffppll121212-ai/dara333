package com.example.data.repository

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.AssistantSettings
import com.example.domain.model.HighlightAccent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "assistant_settings"
)

interface SettingsRepository {
    val settingsFlow: Flow<AssistantSettings>
    suspend fun setShowHighlightRing(enabled: Boolean)
    suspend fun setAnimateArrow(enabled: Boolean)
    suspend fun setHighlightAccent(accent: HighlightAccent)
    suspend fun setUseDynamicColor(enabled: Boolean)
    suspend fun setRequireConfirmationBeforeAutomation(enabled: Boolean)
    suspend fun setEnableScreenExtraction(enabled: Boolean)
    suspend fun setEnableAutoTargetSelection(enabled: Boolean)
}

class DataStoreSettingsRepository(
    private val context: Context
) : SettingsRepository {

    private object Keys {
        val SHOW_HIGHLIGHT_RING = booleanPreferencesKey("show_highlight_ring")
        val ANIMATE_ARROW = booleanPreferencesKey("animate_arrow")
        val HIGHLIGHT_ACCENT = stringPreferencesKey("highlight_accent")
        val USE_DYNAMIC_COLOR = booleanPreferencesKey("use_dynamic_color")
        val REQUIRE_CONFIRMATION_AUTOMATION = booleanPreferencesKey("require_confirmation_automation")
        val ENABLE_SCREEN_EXTRACTION = booleanPreferencesKey("enable_screen_extraction")
        val ENABLE_AUTO_TARGET_SELECTION = booleanPreferencesKey("enable_auto_target_selection")
    }

    override val settingsFlow: Flow<AssistantSettings> = context.settingsDataStore.data.map { prefs ->
        val accentName = prefs[Keys.HIGHLIGHT_ACCENT] ?: HighlightAccent.AMBER.name
        val accent = runCatching { HighlightAccent.valueOf(accentName) }
            .getOrDefault(HighlightAccent.AMBER)
        AssistantSettings(
            showHighlightRing = prefs[Keys.SHOW_HIGHLIGHT_RING] ?: true,
            animateArrow = prefs[Keys.ANIMATE_ARROW] ?: true,
            highlightAccent = accent,
            useDynamicColor = prefs[Keys.USE_DYNAMIC_COLOR] ?: false,
            requireConfirmationBeforeAutomation = prefs[Keys.REQUIRE_CONFIRMATION_AUTOMATION] ?: true,
            enableScreenExtraction = prefs[Keys.ENABLE_SCREEN_EXTRACTION] ?: true,
            enableAutoTargetSelection = prefs[Keys.ENABLE_AUTO_TARGET_SELECTION] ?: true
        )
    }

    override suspend fun setShowHighlightRing(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.SHOW_HIGHLIGHT_RING] = enabled }
    }

    override suspend fun setAnimateArrow(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.ANIMATE_ARROW] = enabled }
    }

    override suspend fun setHighlightAccent(accent: HighlightAccent) {
        context.settingsDataStore.edit { it[Keys.HIGHLIGHT_ACCENT] = accent.name }
    }

    override suspend fun setUseDynamicColor(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.USE_DYNAMIC_COLOR] = enabled }
    }

    override suspend fun setRequireConfirmationBeforeAutomation(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.REQUIRE_CONFIRMATION_AUTOMATION] = enabled }
    }

    override suspend fun setEnableScreenExtraction(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.ENABLE_SCREEN_EXTRACTION] = enabled }
    }

    override suspend fun setEnableAutoTargetSelection(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.ENABLE_AUTO_TARGET_SELECTION] = enabled }
    }
}
