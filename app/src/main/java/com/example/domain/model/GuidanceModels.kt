package com.example.domain.model

enum class HighlightAccent(val colorInt: Int) {
    TEAL(0xFF0F5C6E.toInt()),
    AMBER(0xFFD97706.toInt()),
    CYAN(0xFF0284C7.toInt())
}

data class AssistantSettings(
    val showHighlightRing: Boolean = true,
    val animateArrow: Boolean = true,
    val highlightAccent: HighlightAccent = HighlightAccent.AMBER,
    val useDynamicColor: Boolean = false,
    val requireConfirmationBeforeAutomation: Boolean = true,
    val enableScreenExtraction: Boolean = true,
    val enableAutoTargetSelection: Boolean = true,
    val geminiApiKey: String = "",
    val localUserName: String = ""
)

data class PermissionReadiness(
    val canDrawOverlays: Boolean = false,
    val isAccessibilityEnabled: Boolean = false,
    val isAccessibilityServiceConnected: Boolean = false,
    val notificationsGranted: Boolean = true
)

data class GuidanceSessionState(
    val isActive: Boolean = false,
    val isOverlayServiceRunning: Boolean = false,
    val taskId: Long? = null,
    val taskTitle: String = "",
    val currentStepIndex: Int = 0,
    val totalSteps: Int = 0,
    val currentStep: TaskStep? = null,
    val extraExplanationFeedback: String? = null,
    val showHighlightRing: Boolean = true,
    val animateArrow: Boolean = true,
    val highlightColorInt: Int = HighlightAccent.AMBER.colorInt,
    val isVisualPointerEnabled: Boolean = true,
    val isWrittenGuideEnabled: Boolean = false,
    val isWrittenGuideMinimized: Boolean = false,
    val isFloatingCardDismissed: Boolean = false,
    val enableScreenExtraction: Boolean = true,
    val enableAutoTargetSelection: Boolean = true,
    val adaptiveInstructionOverride: String? = null,
    val matchedElementLabel: String? = null,
    val screenEvaluationNote: String? = null,
    val isEvaluatingScreen: Boolean = false,
    val isExplanationLoading: Boolean = false,
    val currentScreenPackage: String? = null
) {
    val canGoNext: Boolean
        get() = isActive && totalSteps > 0 && currentStepIndex < totalSteps - 1

    val canGoPrevious: Boolean
        get() = isActive && totalSteps > 0 && currentStepIndex > 0

    val hasAnyOverlayMode: Boolean
        get() = isActive && (isVisualPointerEnabled || isWrittenGuideEnabled)
}
