package com.example.domain.port

import com.example.domain.model.AssistantSettings
import com.example.domain.model.AssistantTask
import com.example.domain.model.GuidanceSessionState
import com.example.domain.model.TargetBounds
import com.example.domain.model.TaskStep
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

data class PlannedStepDraft(
    val title: String,
    val instruction: String,
    val targetHint: String? = null
)

sealed interface TaskPlanResult {
    data class Success(
        val drafts: List<PlannedStepDraft>,
        val replySummary: String? = null
    ) : TaskPlanResult
    data class NotConfigured(val message: String) : TaskPlanResult
    data class Error(val message: String) : TaskPlanResult
}

sealed interface ConnectionTestResult {
    data class Success(val replyText: String) : ConnectionTestResult
    data class Failure(val reason: String) : ConnectionTestResult
}

sealed interface ExtraExplanationResult {
    data class Success(val explanation: String) : ExtraExplanationResult
    data class NotConfigured(val message: String) : ExtraExplanationResult
    data class Error(val message: String) : ExtraExplanationResult
}

enum class StepEvaluationConfidence {
    MATCHED,
    UNCERTAIN,
    SCREEN_UNREADABLE
}

sealed interface StepEvaluationResult {
    data class Success(
        val updatedInstruction: String?,
        val matchedElementLabel: String?,
        val confidence: StepEvaluationConfidence,
        val note: String?
    ) : StepEvaluationResult
    data class NotConfigured(val message: String) : StepEvaluationResult
    data class Error(val message: String) : StepEvaluationResult
}

sealed interface OptionNotFoundResult {
    data class Success(
        val alternativeGuidance: String,
        val clarificationQuestion: String?,
        val matchedAlternativeLabel: String?
    ) : OptionNotFoundResult
    data class NotConfigured(val message: String) : OptionNotFoundResult
    data class Error(val message: String) : OptionNotFoundResult
}

/**
 * Decouples UI and task storage from the AI planning and screen-evaluation engine.
 */
interface TaskPlannerGateway {
    val isConfigured: Boolean
    suspend fun planTask(userRequest: String): TaskPlanResult
    suspend fun requestExtraExplanation(taskRequest: String, step: TaskStep): ExtraExplanationResult

    suspend fun requestExtraExplanationWithContext(
        taskRequest: String,
        step: TaskStep,
        visibleElements: List<ScreenElementSnapshot>
    ): ExtraExplanationResult = requestExtraExplanation(taskRequest, step)

    suspend fun evaluateStepOnScreen(
        taskRequest: String,
        step: TaskStep,
        visibleElements: List<ScreenElementSnapshot>,
        screenPackage: String?
    ): StepEvaluationResult = StepEvaluationResult.NotConfigured(
        "أدخل مفتاح Gemini في الإعدادات لإعادة تقييم الشاشة."
    )

    suspend fun reportOptionNotFound(
        taskRequest: String,
        step: TaskStep,
        visibleElements: List<ScreenElementSnapshot>,
        screenPackage: String?
    ): OptionNotFoundResult = OptionNotFoundResult.NotConfigured(
        "أدخل مفتاح Gemini في الإعدادات أولاً لاقتراح بديل عند عدم العثور على الخيار."
    )

    suspend fun testConnection(overrideApiKey: String? = null): ConnectionTestResult {
        return if (isConfigured) {
            ConnectionTestResult.Success("متصل ✅")
        } else {
            ConnectionTestResult.Failure("أدخل مفتاح Gemini في الإعدادات أولاً")
        }
    }
}

class UnconfiguredAiPlannerGateway : TaskPlannerGateway {
    override val isConfigured: Boolean = false

    override suspend fun planTask(userRequest: String): TaskPlanResult {
        return TaskPlanResult.NotConfigured(
            "أدخل مفتاح Gemini في الإعدادات أولاً (محرك التحليل غير متصل)."
        )
    }

    override suspend fun requestExtraExplanation(
        taskRequest: String,
        step: TaskStep
    ): ExtraExplanationResult {
        return ExtraExplanationResult.NotConfigured(
            "ميزة الشرح الإضافي غير متصلة — أدخل مفتاح Gemini في الإعدادات أولاً."
        )
    }
}

data class ScreenElementSnapshot(
    val packageName: String,
    val viewIdResourceName: String?,
    val contentDescription: String?,
    val text: String?,
    val bounds: TargetBounds,
    val isClickable: Boolean
)

data class ScreenChangeSignal(
    val packageName: String?,
    val timestampMillis: Long
)

/**
 * Contract for inspecting visible UI elements via AccessibilityService.
 * Security mandate: password, sensitive, and typed editable fields are never captured or exposed.
 */
interface ScreenInspectorPort {
    val isServiceConnected: StateFlow<Boolean>
    val screenChangeEvents: Flow<ScreenChangeSignal>
        get() = emptyFlow()

    suspend fun captureVisibleInteractiveElements(): List<ScreenElementSnapshot>
}

/**
 * Extension port reserved for future Smart Browser guided navigation.
 */
sealed interface SmartBrowserResult {
    data class Ready(val targetSelectorHint: String) : SmartBrowserResult
    data class NotImplemented(val reason: String) : SmartBrowserResult
}

interface SmartBrowserPort {
    val isAvailable: Boolean
    suspend fun prepareGuidedNavigation(url: String, goal: String): SmartBrowserResult
}

class UnconfiguredSmartBrowserPort : SmartBrowserPort {
    override val isAvailable: Boolean = false
    override suspend fun prepareGuidedNavigation(url: String, goal: String): SmartBrowserResult {
        return SmartBrowserResult.NotImplemented(
            "وحدة المتصفح الذكي مجهزة كواجهة برمجية ولم تُفعّل بعد."
        )
    }
}

/**
 * Extension port reserved for zero-auto-click policy / future explicit automation.
 */
sealed interface AutomationResult {
    data object Executed : AutomationResult
    data class NotImplemented(val reason: String) : AutomationResult
}

interface AutomationExecutorPort {
    val isSupported: Boolean
    suspend fun executeStep(step: TaskStep): AutomationResult
}

class UnconfiguredAutomationExecutorPort : AutomationExecutorPort {
    override val isSupported: Boolean = false
    override suspend fun executeStep(step: TaskStep): AutomationResult {
        return AutomationResult.NotImplemented(
            "وحدة التحكم الآلي معطلة حفاظاً على تحكم المستخدم الكامل."
        )
    }
}

/**
 * Controls the floating visual guidance overlay and Floating Smart Guide lifecycle.
 */
interface OverlayControllerPort {
    val guidanceState: StateFlow<GuidanceSessionState>
    fun startGuidance(
        task: AssistantTask,
        settings: AssistantSettings,
        enableVisualPointer: Boolean = true,
        enableWrittenGuide: Boolean = false
    )
    fun stopGuidance()
    fun nextStep()
    fun previousStep()
    fun requestAdditionalExplanation()
    fun reportOptionNotFound()
    fun setWrittenGuideMinimized(minimized: Boolean)
    fun closeWrittenGuide()
}
