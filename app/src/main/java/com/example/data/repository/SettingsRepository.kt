package com.example.data.repository

import android.content.Context
import android.content.SharedPreferences
import com.example.domain.model.AssistantSettings
import com.example.domain.model.HighlightAccent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

interface SettingsRepository {
    val settingsFlow: Flow<AssistantSettings>
    val currentSettings: AssistantSettings
    suspend fun setShowHighlightRing(enabled: Boolean)
    suspend fun setAnimateArrow(enabled: Boolean)
    suspend fun setHighlightAccent(accent: HighlightAccent)
    suspend fun setUseDynamicColor(enabled: Boolean)
    suspend fun setRequireConfirmationBeforeAutomation(enabled: Boolean)
    suspend fun setEnableScreenExtraction(enabled: Boolean)
    suspend fun setEnableAutoTargetSelection(enabled: Boolean)
    suspend fun setGeminiApiKey(apiKey: String)
    suspend fun setLocalUserName(name: String)
}

class SharedPreferencesSettingsRepository(
    context: Context,
    prefsName: String = PREFS_NAME
) : SettingsRepository {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    private val _settingsFlow = MutableStateFlow(readSettings())
    override val settingsFlow: Flow<AssistantSettings> = _settingsFlow.asStateFlow()

    override val currentSettings: AssistantSettings
        get() = _settingsFlow.value

    private fun readSettings(): AssistantSettings {
        val accentName = prefs.getString(KEY_HIGHLIGHT_ACCENT, HighlightAccent.AMBER.name)
            ?: HighlightAccent.AMBER.name
        val accent = runCatching { HighlightAccent.valueOf(accentName) }
            .getOrDefault(HighlightAccent.AMBER)
        return AssistantSettings(
            showHighlightRing = prefs.getBoolean(KEY_SHOW_HIGHLIGHT_RING, true),
            animateArrow = prefs.getBoolean(KEY_ANIMATE_ARROW, true),
            highlightAccent = accent,
            useDynamicColor = prefs.getBoolean(KEY_USE_DYNAMIC_COLOR, false),
            requireConfirmationBeforeAutomation = prefs.getBoolean(KEY_REQUIRE_CONFIRMATION_AUTOMATION, true),
            enableScreenExtraction = prefs.getBoolean(KEY_ENABLE_SCREEN_EXTRACTION, true),
            enableAutoTargetSelection = prefs.getBoolean(KEY_ENABLE_AUTO_TARGET_SELECTION, true),
            geminiApiKey = (prefs.getString(KEY_GEMINI_API_KEY, null)
                ?: prefs.getString(LEGACY_KEY_GEMINI_API_KEY, ""))
                ?.trim()
                .orEmpty(),
            localUserName = prefs.getString(KEY_LOCAL_USER_NAME, "")?.trim().orEmpty()
        )
    }

    override suspend fun setShowHighlightRing(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_HIGHLIGHT_RING, enabled).apply()
        _settingsFlow.update { it.copy(showHighlightRing = enabled) }
    }

    override suspend fun setAnimateArrow(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ANIMATE_ARROW, enabled).apply()
        _settingsFlow.update { it.copy(animateArrow = enabled) }
    }

    override suspend fun setHighlightAccent(accent: HighlightAccent) {
        prefs.edit().putString(KEY_HIGHLIGHT_ACCENT, accent.name).apply()
        _settingsFlow.update { it.copy(highlightAccent = accent) }
    }

    override suspend fun setUseDynamicColor(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_USE_DYNAMIC_COLOR, enabled).apply()
        _settingsFlow.update { it.copy(useDynamicColor = enabled) }
    }

    override suspend fun setRequireConfirmationBeforeAutomation(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REQUIRE_CONFIRMATION_AUTOMATION, enabled).apply()
        _settingsFlow.update { it.copy(requireConfirmationBeforeAutomation = enabled) }
    }

    override suspend fun setEnableScreenExtraction(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLE_SCREEN_EXTRACTION, enabled).apply()
        _settingsFlow.update { it.copy(enableScreenExtraction = enabled) }
    }

    override suspend fun setEnableAutoTargetSelection(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLE_AUTO_TARGET_SELECTION, enabled).apply()
        _settingsFlow.update { it.copy(enableAutoTargetSelection = enabled) }
    }

    override suspend fun setGeminiApiKey(apiKey: String) {
        val clean = apiKey.trim()
        prefs.edit()
            .putString(KEY_GEMINI_API_KEY, clean)
            .remove(LEGACY_KEY_GEMINI_API_KEY)
            .commit()
        _settingsFlow.update { it.copy(geminiApiKey = clean) }
    }

    override suspend fun setLocalUserName(name: String) {
        val clean = name.trim()
        prefs.edit().putString(KEY_LOCAL_USER_NAME, clean).commit()
        _settingsFlow.update { it.copy(localUserName = clean) }
    }

    companion object {
        const val PREFS_NAME = "smart_assistant_prefs"
        const val KEY_GEMINI_API_KEY = "GEMINI_API_KEY"
        private const val LEGACY_KEY_GEMINI_API_KEY = "gemini_api_key"
        private const val KEY_SHOW_HIGHLIGHT_RING = "show_highlight_ring"
        private const val KEY_ANIMATE_ARROW = "animate_arrow"
        private const val KEY_HIGHLIGHT_ACCENT = "highlight_accent"
        private const val KEY_USE_DYNAMIC_COLOR = "use_dynamic_color"
        private const val KEY_REQUIRE_CONFIRMATION_AUTOMATION = "require_confirmation_automation"
        private const val KEY_ENABLE_SCREEN_EXTRACTION = "enable_screen_extraction"
        private const val KEY_ENABLE_AUTO_TARGET_SELECTION = "enable_auto_target_selection"
        private const val KEY_LOCAL_USER_NAME = "local_user_name"
    }
}
