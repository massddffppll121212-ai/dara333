package com.example.service

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.data.repository.TaskRepository
import com.example.domain.model.AssistantSettings
import com.example.domain.model.AssistantTask
import com.example.domain.model.GuidanceSessionState
import com.example.domain.model.TargetBounds
import com.example.domain.model.TaskStep
import com.example.domain.port.ExtraExplanationResult
import com.example.domain.port.OptionNotFoundResult
import com.example.domain.port.OverlayControllerPort
import com.example.domain.port.ScreenElementSnapshot
import com.example.domain.port.ScreenInspectorPort
import com.example.domain.port.StepEvaluationConfidence
import com.example.domain.port.StepEvaluationResult
import com.example.domain.port.TaskPlannerGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Coordinates the active guidance session state between UI, Room TaskRepository,
 * ScreenInspectorPort (AccessibilityService), AI planning/evaluation gateway, and GuidanceOverlayService.
 */
@OptIn(FlowPreview::class)
class GuidanceSessionCoordinator(
    private val context: Context,
    private val taskRepository: TaskRepository,
    private var taskPlannerGateway: TaskPlannerGateway,
    private val screenInspectorPort: ScreenInspectorPort = AssistantAccessibilityService.inspectorPort
) : OverlayControllerPort {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeTask: AssistantTask? = null
    private var stepTransitionJob: Job? = null
    private var explanationJob: Job? = null
    private var screenEvaluationJob: Job? = null

    private val _guidanceState = MutableStateFlow(GuidanceSessionState())
    override val guidanceState: StateFlow<GuidanceSessionState> = _guidanceState.asStateFlow()

    init {
        scope.launch {
            screenInspectorPort.screenChangeEvents
                .debounce(SCREEN_CHANGE_DEBOUNCE_MS)
                .collect { signal ->
                    val current = _guidanceState.value
                    if (!current.isActive || !current.hasAnyOverlayMode) return@collect
                    if (!current.enableScreenExtraction) return@collect

                    val step = current.currentStep ?: return@collect
                    _guidanceState.update { state ->
                        if (state.isActive && state.taskId == current.taskId) {
                            state.copy(currentScreenPackage = signal.packageName)
                        } else {
                            state
                        }
                    }
                    scheduleStepEvaluation(step = step, screenPackage = signal.packageName)
                }
        }
    }

    internal fun updatePlannerGatewayForTesting(gateway: TaskPlannerGateway) {
        taskPlannerGateway = gateway
    }

    override fun startGuidance(
        task: AssistantTask,
        settings: AssistantSettings,
        enableVisualPointer: Boolean,
        enableWrittenGuide: Boolean
    ) {
        if (task.steps.isEmpty()) return
        stepTransitionJob?.cancel()
        explanationJob?.cancel()
        screenEvaluationJob?.cancel()
        explanationJob = null
        screenEvaluationJob = null

        val resolvedVisual = if (!enableVisualPointer && !enableWrittenGuide) true else enableVisualPointer
        activeTask = task
        val startIndex = task.activeStepIndex.coerceIn(0, task.steps.lastIndex)
        val step = task.steps[startIndex]

        _guidanceState.value = GuidanceSessionState(
            isActive = true,
            isOverlayServiceRunning = _guidanceState.value.isOverlayServiceRunning,
            taskId = task.id,
            taskTitle = task.userRequest,
            currentStepIndex = startIndex,
            totalSteps = task.steps.size,
            currentStep = step,
            extraExplanationFeedback = null,
            showHighlightRing = settings.showHighlightRing,
            animateArrow = settings.animateArrow,
            highlightColorInt = settings.highlightAccent.colorInt,
            isVisualPointerEnabled = resolvedVisual,
            isWrittenGuideEnabled = enableWrittenGuide,
            isWrittenGuideMinimized = false,
            enableScreenExtraction = settings.enableScreenExtraction,
            enableAutoTargetSelection = settings.enableAutoTargetSelection
        )

        AssistantAccessibilityService.setScreenChangeTrackingEnabled(settings.enableScreenExtraction)

        stepTransitionJob = scope.launch {
            resolveAndEvaluateStep(step, screenPackage = _guidanceState.value.currentScreenPackage)
            if (_guidanceState.value.isActive && _guidanceState.value.taskId == task.id) {
                taskRepository.setActiveStep(task.id, startIndex)
            }
        }

        launchOverlayServiceIfPermitted()
    }

    fun startWrittenGuide(
        task: AssistantTask,
        settings: AssistantSettings,
        includeVisualPointer: Boolean = false
    ) {
        val current = _guidanceState.value
        if (current.isActive && current.taskId == task.id) {
            _guidanceState.update { state ->
                state.copy(
                    isVisualPointerEnabled = includeVisualPointer || state.isVisualPointerEnabled,
                    isWrittenGuideEnabled = true,
                    isWrittenGuideMinimized = false,
                    isFloatingCardDismissed = false,
                    enableScreenExtraction = settings.enableScreenExtraction,
                    enableAutoTargetSelection = settings.enableAutoTargetSelection
                )
            }
            AssistantAccessibilityService.setScreenChangeTrackingEnabled(settings.enableScreenExtraction)
            current.currentStep?.let { step ->
                scheduleStepEvaluation(step, current.currentScreenPackage)
            }
            launchOverlayServiceIfPermitted()
        } else {
            startGuidance(
                task = task,
                settings = settings,
                enableVisualPointer = includeVisualPointer,
                enableWrittenGuide = true
            )
        }
    }

    fun toggleWrittenGuideMode(task: AssistantTask, settings: AssistantSettings) {
        val current = _guidanceState.value
        if (!current.isActive || current.taskId != task.id) {
            startGuidance(
                task = task,
                settings = settings,
                enableVisualPointer = false,
                enableWrittenGuide = true
            )
            return
        }
        if (!current.isWrittenGuideEnabled) {
            _guidanceState.update {
                it.copy(
                    isWrittenGuideEnabled = true,
                    isWrittenGuideMinimized = false,
                    isFloatingCardDismissed = false
                )
            }
            current.currentStep?.let { scheduleStepEvaluation(it, current.currentScreenPackage) }
            syncOverlayServiceIfNeeded()
        } else {
            closeWrittenGuide()
        }
    }

    fun toggleVisualPointerMode(task: AssistantTask, settings: AssistantSettings) {
        val current = _guidanceState.value
        if (!current.isActive || current.taskId != task.id) {
            startGuidance(
                task = task,
                settings = settings,
                enableVisualPointer = true,
                enableWrittenGuide = false
            )
            return
        }
        val nextPointer = !current.isVisualPointerEnabled
        if (!nextPointer && !current.isWrittenGuideEnabled) {
            stopGuidance()
        } else {
            _guidanceState.update { it.copy(isVisualPointerEnabled = nextPointer) }
            if (nextPointer) {
                current.currentStep?.let { scheduleStepEvaluation(it, current.currentScreenPackage) }
            }
            syncOverlayServiceIfNeeded()
        }
    }

    override fun setWrittenGuideMinimized(minimized: Boolean) {
        _guidanceState.update { state ->
            if (!state.isActive || !state.isWrittenGuideEnabled) state
            else state.copy(isWrittenGuideMinimized = minimized)
        }
    }

    override fun closeWrittenGuide() {
        val current = _guidanceState.value
        if (!current.isActive) return
        if (current.isVisualPointerEnabled) {
            _guidanceState.update {
                it.copy(
                    isWrittenGuideEnabled = false,
                    isWrittenGuideMinimized = false,
                    isFloatingCardDismissed = true
                )
            }
        } else {
            stopGuidance()
        }
    }

    fun syncOverlayServiceIfNeeded() {
        if (_guidanceState.value.isActive && _guidanceState.value.hasAnyOverlayMode &&
            !_guidanceState.value.isOverlayServiceRunning
        ) {
            launchOverlayServiceIfPermitted()
        }
    }

    internal fun markOverlayServiceRunning(running: Boolean) {
        _guidanceState.update { it.copy(isOverlayServiceRunning = running) }
    }

    internal fun markOverlayServiceStopped() {
        _guidanceState.update { it.copy(isOverlayServiceRunning = false) }
    }

    private fun launchOverlayServiceIfPermitted() {
        if (!PermissionHelper.canDrawOverlays(context)) return
        val intent = Intent(context, GuidanceOverlayService::class.java).apply {
            action = GuidanceOverlayService.ACTION_START_GUIDANCE
        }
        try {
            ContextCompat.startForegroundService(context, intent)
        } catch (e: RuntimeException) {
            Log.e(TAG, "Unable to start GuidanceOverlayService in foreground", e)
            markOverlayServiceStopped()
        }
    }

    fun updateVisualSettings(settings: AssistantSettings) {
        val wasExtractionEnabled = _guidanceState.value.enableScreenExtraction
        val wasAutoSelectEnabled = _guidanceState.value.enableAutoTargetSelection
        _guidanceState.update { state ->
            val clearedBoundsStep = if (!settings.enableScreenExtraction || !settings.enableAutoTargetSelection) {
                state.currentStep?.copy(targetBounds = null)
            } else {
                state.currentStep
            }
            state.copy(
                showHighlightRing = settings.showHighlightRing,
                animateArrow = settings.animateArrow,
                highlightColorInt = settings.highlightAccent.colorInt,
                enableScreenExtraction = settings.enableScreenExtraction,
                enableAutoTargetSelection = settings.enableAutoTargetSelection,
                currentStep = clearedBoundsStep,
                matchedElementLabel = if (!settings.enableScreenExtraction) null else state.matchedElementLabel,
                screenEvaluationNote = if (!settings.enableScreenExtraction && state.isWrittenGuideEnabled) {
                    "استخراج عناصر الشاشة متوقف من الإعدادات؛ تُعرض التعليمات العامة فقط."
                } else {
                    state.screenEvaluationNote
                }
            )
        }
        val activeAndExtracting = _guidanceState.value.isActive && settings.enableScreenExtraction
        AssistantAccessibilityService.setScreenChangeTrackingEnabled(activeAndExtracting)

        val current = _guidanceState.value
        if (current.isActive && settings.enableScreenExtraction &&
            (!wasExtractionEnabled || (!wasAutoSelectEnabled && settings.enableAutoTargetSelection))
        ) {
            current.currentStep?.let { scheduleStepEvaluation(it, current.currentScreenPackage) }
        }
    }

    override fun stopGuidance() {
        stepTransitionJob?.cancel()
        stepTransitionJob = null
        explanationJob?.cancel()
        explanationJob = null
        screenEvaluationJob?.cancel()
        screenEvaluationJob = null
        activeTask = null
        AssistantAccessibilityService.setScreenChangeTrackingEnabled(false)
        _guidanceState.value = GuidanceSessionState(isActive = false, isOverlayServiceRunning = false)
        context.stopService(Intent(context, GuidanceOverlayService::class.java))
    }

    override fun nextStep() {
        val current = _guidanceState.value
        if (!current.canGoNext) return
        navigateToStepIndex(current.taskId ?: return, current.currentStepIndex + 1)
    }

    override fun previousStep() {
        val current = _guidanceState.value
        if (!current.canGoPrevious) return
        navigateToStepIndex(current.taskId ?: return, current.currentStepIndex - 1)
    }

    private fun navigateToStepIndex(taskId: Long, targetIndex: Int) {
        stepTransitionJob?.cancel()
        explanationJob?.cancel()
        screenEvaluationJob?.cancel()
        explanationJob = null
        screenEvaluationJob = null

        // Update state synchronously if the target step is already in activeTask so rapid taps
        // advance/rewind cleanly without waiting for Room I/O.
        val cachedStep = activeTask?.steps?.getOrNull(targetIndex)
        if (cachedStep != null) {
            _guidanceState.update { state ->
                if (!state.isActive || state.taskId != taskId) return@update state
                state.copy(
                    currentStepIndex = targetIndex,
                    currentStep = cachedStep,
                    extraExplanationFeedback = null,
                    adaptiveInstructionOverride = null,
                    matchedElementLabel = null,
                    screenEvaluationNote = null,
                    isExplanationLoading = false,
                    isEvaluatingScreen = false
                )
            }
        }

        stepTransitionJob = scope.launch {
            val latestTask = taskRepository.getTaskById(taskId) ?: activeTask ?: return@launch
            val currentState = _guidanceState.value
            if (!currentState.isActive || currentState.taskId != taskId) return@launch

            activeTask = latestTask
            val resolvedStep = latestTask.steps.getOrNull(targetIndex) ?: return@launch
            _guidanceState.update { state ->
                if (!state.isActive || state.taskId != taskId) return@update state
                state.copy(
                    totalSteps = latestTask.steps.size,
                    currentStepIndex = targetIndex,
                    currentStep = resolvedStep,
                    extraExplanationFeedback = null,
                    adaptiveInstructionOverride = null,
                    matchedElementLabel = null,
                    screenEvaluationNote = null,
                    isExplanationLoading = false
                )
            }
            resolveAndEvaluateStep(resolvedStep, screenPackage = _guidanceState.value.currentScreenPackage)
            if (_guidanceState.value.isActive && _guidanceState.value.taskId == taskId) {
                taskRepository.setActiveStep(latestTask.id, targetIndex)
            }
        }
    }

    override fun requestAdditionalExplanation() {
        val task = activeTask ?: return
        val currentState = _guidanceState.value
        val step = currentState.currentStep ?: return
        if (!currentState.isActive) return

        explanationJob?.cancel()
        _guidanceState.update {
            if (it.isActive && it.taskId == task.id) it.copy(isExplanationLoading = true) else it
        }
        explanationJob = scope.launch {
            val visibleElements = if (currentState.enableScreenExtraction &&
                screenInspectorPort.isServiceConnected.value
            ) {
                screenInspectorPort.captureVisibleInteractiveElements()
            } else {
                emptyList()
            }
            val result = taskPlannerGateway.requestExtraExplanationWithContext(
                taskRequest = task.userRequest,
                step = step,
                visibleElements = visibleElements
            )
            val feedback = when (result) {
                is ExtraExplanationResult.Success -> result.explanation
                is ExtraExplanationResult.NotConfigured -> result.message
                is ExtraExplanationResult.Error -> result.message
            }
            _guidanceState.update { state ->
                if (state.isActive && state.taskId == task.id && state.currentStep?.id == step.id) {
                    state.copy(
                        extraExplanationFeedback = feedback,
                        isExplanationLoading = false
                    )
                } else {
                    state
                }
            }
        }
    }

    override fun reportOptionNotFound() {
        val task = activeTask ?: return
        val currentState = _guidanceState.value
        val step = currentState.currentStep ?: return
        if (!currentState.isActive) return

        explanationJob?.cancel()
        _guidanceState.update {
            if (it.isActive && it.taskId == task.id) it.copy(isExplanationLoading = true) else it
        }
        explanationJob = scope.launch {
            val visibleElements = if (currentState.enableScreenExtraction &&
                screenInspectorPort.isServiceConnected.value
            ) {
                screenInspectorPort.captureVisibleInteractiveElements()
            } else {
                emptyList()
            }
            val feedback = when (
                val result = taskPlannerGateway.reportOptionNotFound(
                    taskRequest = task.userRequest,
                    step = step,
                    visibleElements = visibleElements,
                    screenPackage = currentState.currentScreenPackage
                )
            ) {
                is OptionNotFoundResult.Success -> buildString {
                    append(result.alternativeGuidance)
                    if (!result.matchedAlternativeLabel.isNullOrBlank()) {
                        append("\nالعنصر الظاهر المقترح: «${result.matchedAlternativeLabel}»")
                    }
                    if (!result.clarificationQuestion.isNullOrBlank()) {
                        append("\nتوضيح مطلوب منك: ${result.clarificationQuestion}")
                    }
                }
                is OptionNotFoundResult.NotConfigured -> result.message
                is OptionNotFoundResult.Error -> result.message
            }
            _guidanceState.update { state ->
                if (state.isActive && state.taskId == task.id && state.currentStep?.id == step.id) {
                    state.copy(
                        extraExplanationFeedback = feedback,
                        isExplanationLoading = false
                    )
                } else {
                    state
                }
            }
        }
    }

    private fun scheduleStepEvaluation(step: TaskStep, screenPackage: String?) {
        screenEvaluationJob?.cancel()
        screenEvaluationJob = scope.launch {
            resolveAndEvaluateStep(step, screenPackage)
        }
    }

    private suspend fun resolveAndEvaluateStep(step: TaskStep, screenPackage: String?) {
        val stateBefore = _guidanceState.value
        if (!stateBefore.isActive || stateBefore.taskId != step.taskId) return

        if (!stateBefore.enableScreenExtraction) {
            _guidanceState.update { state ->
                if (state.isActive && state.taskId == step.taskId && state.currentStep?.id == step.id) {
                    state.copy(
                        matchedElementLabel = null,
                        isEvaluatingScreen = false,
                        screenEvaluationNote = if (state.isWrittenGuideEnabled) {
                            "استخراج عناصر الشاشة متوقف من الإعدادات؛ تُعرض التعليمات العامة فقط."
                        } else {
                            null
                        }
                    )
                } else {
                    state
                }
            }
            return
        }

        if (!screenInspectorPort.isServiceConnected.value) {
            _guidanceState.update { state ->
                if (state.isActive && state.taskId == step.taskId && state.currentStep?.id == step.id) {
                    state.copy(
                        matchedElementLabel = null,
                        isEvaluatingScreen = false,
                        screenEvaluationNote = if (state.isWrittenGuideEnabled) {
                            "خدمة إمكانية الوصول غير مفعّلة، لذا لا يمكن مطابقة أزرار الشاشة الحالية."
                        } else {
                            null
                        }
                    )
                } else {
                    state
                }
            }
            return
        }

        val elements = screenInspectorPort.captureVisibleInteractiveElements()
        val matchedSnapshot = findBestMatchingElement(step, elements)
        val autoBounds = if (stateBefore.enableAutoTargetSelection) {
            step.targetBounds ?: matchedSnapshot?.bounds
        } else {
            step.targetBounds
        }
        val matchedLabel = matchedSnapshot?.bestDisplayLabel()

        _guidanceState.update { state ->
            if (state.isActive && state.taskId == step.taskId && state.currentStep?.id == step.id) {
                state.copy(
                    currentStep = state.currentStep.copy(targetBounds = autoBounds),
                    matchedElementLabel = matchedLabel,
                    isEvaluatingScreen = state.isWrittenGuideEnabled && elements.isNotEmpty() && taskPlannerGateway.isConfigured,
                    screenEvaluationNote = when {
                        elements.isEmpty() && state.isWrittenGuideEnabled ->
                            "تعذّرت قراءة عناصر هذه الشاشة (مثل محتوى الويب أو شاشة محمية)، لذا اتبع الخطوة المكتوبة أو أخبرنا بما يظهر أمامك."
                        !state.enableAutoTargetSelection && matchedLabel != null && state.isWrittenGuideEnabled ->
                            "اختيار الهدف التلقائي معطّل؛ العنصر القريب على الشاشة: «$matchedLabel»."
                        else -> null
                    }
                )
            } else {
                state
            }
        }

        // Run AI screen re-evaluation only when Floating Smart Guide is active and elements are readable.
        val afterLocal = _guidanceState.value
        if (!afterLocal.isWrittenGuideEnabled || elements.isEmpty() || !taskPlannerGateway.isConfigured) {
            return
        }

        when (
            val eval = taskPlannerGateway.evaluateStepOnScreen(
                taskRequest = activeTask?.userRequest ?: afterLocal.taskTitle,
                step = step,
                visibleElements = elements,
                screenPackage = screenPackage ?: elements.firstOrNull()?.packageName
            )
        ) {
            is StepEvaluationResult.Success -> {
                val aiMatchedBounds = if (afterLocal.enableAutoTargetSelection && eval.matchedElementLabel != null) {
                    findElementByLabel(eval.matchedElementLabel, elements)?.bounds ?: autoBounds
                } else {
                    autoBounds
                }
                _guidanceState.update { state ->
                    if (state.isActive && state.taskId == step.taskId && state.currentStep?.id == step.id) {
                        state.copy(
                            currentStep = state.currentStep.copy(targetBounds = aiMatchedBounds),
                            adaptiveInstructionOverride = eval.updatedInstruction,
                            matchedElementLabel = eval.matchedElementLabel ?: state.matchedElementLabel,
                            screenEvaluationNote = when {
                                !eval.note.isNullOrBlank() -> eval.note
                                eval.confidence == StepEvaluationConfidence.UNCERTAIN ->
                                    "لم يتم التأكد من وجود الزر المطلوب على هذه الشاشة."
                                else -> state.screenEvaluationNote
                            },
                            isEvaluatingScreen = false
                        )
                    } else {
                        state
                    }
                }
            }
            is StepEvaluationResult.NotConfigured,
            is StepEvaluationResult.Error -> {
                _guidanceState.update { state ->
                    if (state.isActive && state.taskId == step.taskId && state.currentStep?.id == step.id) {
                        state.copy(isEvaluatingScreen = false)
                    } else {
                        state
                    }
                }
            }
        }
    }

    private fun findBestMatchingElement(
        step: TaskStep,
        elements: List<ScreenElementSnapshot>
    ): ScreenElementSnapshot? {
        if (elements.isEmpty()) return null
        val viewIdHint = step.targetViewId?.trim()?.takeIf { it.isNotEmpty() }
        if (viewIdHint != null) {
            val byId = elements.firstOrNull {
                it.viewIdResourceName?.equals(viewIdHint, ignoreCase = true) == true
            }
            if (byId != null) return byId
        }
        val textHint = step.targetHint?.trim()?.takeIf { it.isNotEmpty() }
        if (textHint != null) {
            val byText = elements.firstOrNull { element ->
                element.text?.contains(textHint, ignoreCase = true) == true ||
                    element.contentDescription?.contains(textHint, ignoreCase = true) == true
            }
            if (byText != null) return byText
        }
        return null
    }

    private fun findElementByLabel(
        label: String,
        elements: List<ScreenElementSnapshot>
    ): ScreenElementSnapshot? {
        return elements.firstOrNull { element ->
            element.text?.equals(label, ignoreCase = true) == true ||
                element.contentDescription?.equals(label, ignoreCase = true) == true ||
                element.text?.contains(label, ignoreCase = true) == true ||
                element.contentDescription?.contains(label, ignoreCase = true) == true
        }
    }

    private fun ScreenElementSnapshot.bestDisplayLabel(): String? {
        return text?.takeIf { it.isNotBlank() }
            ?: contentDescription?.takeIf { it.isNotBlank() }
            ?: viewIdResourceName?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }

    companion object {
        private const val TAG = "GuidanceCoordinator"
        private const val SCREEN_CHANGE_DEBOUNCE_MS = 450L
    }
}
