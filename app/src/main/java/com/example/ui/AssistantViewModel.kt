package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.R
import com.example.data.repository.SettingsRepository
import com.example.data.repository.TaskRepository
import com.example.domain.model.AssistantSettings
import com.example.domain.model.AssistantTask
import com.example.domain.model.GuidanceSessionState
import com.example.domain.model.HighlightAccent
import com.example.domain.model.PermissionReadiness
import com.example.domain.model.StepStatus
import com.example.domain.model.TaskStatus
import com.example.domain.port.AutomationExecutorPort
import com.example.domain.port.ConnectionTestResult
import com.example.domain.port.ScreenInspectorPort
import com.example.domain.port.SmartBrowserPort
import com.example.domain.port.TaskPlanResult
import com.example.domain.port.TaskPlannerGateway
import com.example.service.GuidanceSessionCoordinator
import com.example.service.PermissionHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TaskHistoryFilter {
    ALL,
    ACTIVE,
    COMPLETED
}

data class AssistantUiState(
    val requestInput: String = "",
    val allTasks: List<AssistantTask> = emptyList(),
    val selectedTask: AssistantTask? = null,
    val settings: AssistantSettings = AssistantSettings(),
    val guidanceState: GuidanceSessionState = GuidanceSessionState(),
    val permissionReadiness: PermissionReadiness = PermissionReadiness(),
    val historyFilter: TaskHistoryFilter = TaskHistoryFilter.ALL,
    val isAiConfigured: Boolean = false,
    val isPlanningTask: Boolean = false,
    val isTestingConnection: Boolean = false,
    val connectionTestSuccess: Boolean? = null,
    val connectionStatusDetail: String? = null,
    val isSmartBrowserAvailable: Boolean = false,
    val isAutomationSupported: Boolean = false,
    val feedbackMessage: String? = null,
    val navigateToCurrentTaskEvent: Boolean = false
) {
    val filteredTasks: List<AssistantTask>
        get() = when (historyFilter) {
            TaskHistoryFilter.ALL -> allTasks
            TaskHistoryFilter.ACTIVE -> allTasks.filter {
                it.status == TaskStatus.AWAITING_AI_PLAN ||
                    it.status == TaskStatus.READY ||
                    it.status == TaskStatus.IN_PROGRESS ||
                    it.status == TaskStatus.PAUSED
            }
            TaskHistoryFilter.COMPLETED -> allTasks.filter {
                it.status == TaskStatus.COMPLETED || it.status == TaskStatus.CANCELLED
            }
        }
}

class AssistantViewModel(
    private val application: Application,
    private val taskRepository: TaskRepository,
    private val settingsRepository: SettingsRepository,
    private val taskPlannerGateway: TaskPlannerGateway,
    private val screenInspectorPort: ScreenInspectorPort,
    private val smartBrowserPort: SmartBrowserPort,
    private val automationExecutorPort: AutomationExecutorPort,
    private val guidanceCoordinator: GuidanceSessionCoordinator
) : AndroidViewModel(application) {

    private val requestInput = MutableStateFlow("")
    private val selectedTaskId = MutableStateFlow<Long?>(null)
    private val historyFilter = MutableStateFlow(TaskHistoryFilter.ALL)
    private val feedbackMessage = MutableStateFlow<String?>(null)
    private val navigateToCurrentTask = MutableStateFlow(false)
    private val isPlanningTask = MutableStateFlow(false)
    private val isTestingConnection = MutableStateFlow(false)
    private val connectionTestSuccess = MutableStateFlow<Boolean?>(null)
    private val connectionStatusDetail = MutableStateFlow<String?>(null)
    private val permissionReadiness = MutableStateFlow(
        PermissionHelper.readPermissionReadiness(
            application,
            screenInspectorPort.isServiceConnected.value
        )
    )

    private val coreDataFlow = combine(
        requestInput,
        taskRepository.observeAllTasks(),
        selectedTaskId,
        settingsRepository.settingsFlow,
        guidanceCoordinator.guidanceState
    ) { input, tasks, selectedId, settings, guidance ->
        CoreBundle(input, tasks, selectedId, settings, guidance)
    }

    private val connectionDataFlow = combine(
        isTestingConnection,
        connectionTestSuccess,
        connectionStatusDetail
    ) { testing, success, detail ->
        ConnectionBundle(testing, success, detail)
    }

    private val metaDataFlow = combine(
        permissionReadiness,
        screenInspectorPort.isServiceConnected,
        historyFilter,
        feedbackMessage,
        navigateToCurrentTask,
        isPlanningTask
    ) { values ->
        val readiness = values[0] as PermissionReadiness
        val connected = values[1] as Boolean
        val filter = values[2] as TaskHistoryFilter
        val feedback = values[3] as String?
        val navigateEvent = values[4] as Boolean
        val planning = values[5] as Boolean
        MetaBundle(
            readiness = readiness.copy(isAccessibilityServiceConnected = connected),
            filter = filter,
            feedback = feedback,
            navigateEvent = navigateEvent,
            isPlanningTask = planning
        )
    }

    val uiState: StateFlow<AssistantUiState> = combine(
        coreDataFlow,
        metaDataFlow,
        connectionDataFlow
    ) { core, meta, conn ->
        val resolvedTask = core.selectedId?.let { id ->
            core.tasks.firstOrNull { it.id == id }
        } ?: core.tasks.firstOrNull {
            it.status == TaskStatus.IN_PROGRESS ||
                it.status == TaskStatus.READY ||
                it.status == TaskStatus.AWAITING_AI_PLAN ||
                it.status == TaskStatus.PAUSED
        } ?: core.tasks.firstOrNull()

        AssistantUiState(
            requestInput = core.input,
            allTasks = core.tasks,
            selectedTask = resolvedTask,
            settings = core.settings,
            guidanceState = core.guidance,
            permissionReadiness = meta.readiness,
            historyFilter = meta.filter,
            isAiConfigured = taskPlannerGateway.isConfigured,
            isPlanningTask = meta.isPlanningTask,
            isTestingConnection = conn.isTesting,
            connectionTestSuccess = conn.testSuccess,
            connectionStatusDetail = conn.statusDetail,
            isSmartBrowserAvailable = smartBrowserPort.isAvailable,
            isAutomationSupported = automationExecutorPort.isSupported,
            feedbackMessage = meta.feedback,
            navigateToCurrentTaskEvent = meta.navigateEvent
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000L),
        initialValue = AssistantUiState(
            isAiConfigured = taskPlannerGateway.isConfigured,
            isSmartBrowserAvailable = smartBrowserPort.isAvailable,
            isAutomationSupported = automationExecutorPort.isSupported
        )
    )

    fun onRequestInputChanged(newValue: String) {
        requestInput.value = newValue
    }

    fun submitSuggestedRequest(suggestion: String) {
        if (isPlanningTask.value) return
        val clean = suggestion.trim()
        if (clean.isEmpty()) return
        requestInput.value = clean
        submitRequest()
    }

    fun submitRequest() {
        if (isPlanningTask.value) return
        val text = requestInput.value.trim()
        if (text.isEmpty()) {
            feedbackMessage.value = application.getString(R.string.feedback_empty_request)
            return
        }

        viewModelScope.launch {
            isPlanningTask.value = true
            try {
                val newTaskId = when (val planResult = taskPlannerGateway.planTask(text)) {
                    is TaskPlanResult.Success -> {
                        taskRepository.createTask(
                            userRequest = text,
                            status = TaskStatus.READY,
                            aiStatusNote = planResult.replySummary,
                            stepDrafts = planResult.drafts
                        )
                    }
                    is TaskPlanResult.NotConfigured -> {
                        feedbackMessage.value = planResult.message
                        taskRepository.createTask(
                            userRequest = text,
                            status = TaskStatus.AWAITING_AI_PLAN,
                            aiStatusNote = planResult.message,
                            stepDrafts = emptyList()
                        )
                    }
                    is TaskPlanResult.Error -> {
                        feedbackMessage.value = planResult.message
                        taskRepository.createTask(
                            userRequest = text,
                            status = TaskStatus.AWAITING_AI_PLAN,
                            aiStatusNote = planResult.message,
                            stepDrafts = emptyList()
                        )
                    }
                }
                requestInput.value = ""
                selectedTaskId.value = newTaskId
                navigateToCurrentTask.value = true
            } finally {
                isPlanningTask.value = false
            }
        }
    }

    fun retryAiPlanning(task: AssistantTask) {
        if (isPlanningTask.value) return
        viewModelScope.launch {
            isPlanningTask.value = true
            try {
                when (val planResult = taskPlannerGateway.planTask(task.userRequest)) {
                    is TaskPlanResult.Success -> {
                        taskRepository.populatePlannedSteps(
                            taskId = task.id,
                            status = TaskStatus.READY,
                            aiStatusNote = planResult.replySummary,
                            stepDrafts = planResult.drafts
                        )
                    }
                    is TaskPlanResult.NotConfigured -> {
                        feedbackMessage.value = planResult.message
                        taskRepository.populatePlannedSteps(
                            taskId = task.id,
                            status = TaskStatus.AWAITING_AI_PLAN,
                            aiStatusNote = planResult.message,
                            stepDrafts = emptyList()
                        )
                    }
                    is TaskPlanResult.Error -> {
                        feedbackMessage.value = planResult.message
                        taskRepository.populatePlannedSteps(
                            taskId = task.id,
                            status = TaskStatus.AWAITING_AI_PLAN,
                            aiStatusNote = planResult.message,
                            stepDrafts = emptyList()
                        )
                    }
                }
            } finally {
                isPlanningTask.value = false
            }
        }
    }

    fun consumeNavigateToCurrentTaskEvent() {
        navigateToCurrentTask.value = false
    }

    fun consumeFeedbackMessage() {
        feedbackMessage.value = null
    }

    fun selectTask(taskId: Long) {
        selectedTaskId.value = taskId
    }

    fun addManualStep(taskId: Long, title: String, instruction: String, targetHint: String?) {
        if (title.isBlank() || instruction.isBlank()) return
        viewModelScope.launch {
            taskRepository.addManualStep(
                taskId = taskId,
                title = title,
                instruction = instruction,
                targetHint = targetHint
            )
        }
    }

    fun updateTaskStatus(taskId: Long, status: TaskStatus) {
        viewModelScope.launch {
            if ((status == TaskStatus.PAUSED || status == TaskStatus.COMPLETED || status == TaskStatus.CANCELLED) &&
                uiState.value.guidanceState.taskId == taskId
            ) {
                guidanceCoordinator.stopGuidance()
            }
            taskRepository.updateTaskStatus(taskId, status)
        }
    }

    fun toggleStepCompleted(taskId: Long, stepId: Long, currentStatus: StepStatus) {
        val nextStatus = if (currentStatus == StepStatus.COMPLETED) {
            StepStatus.PENDING
        } else {
            StepStatus.COMPLETED
        }
        viewModelScope.launch {
            taskRepository.updateStepStatus(taskId, stepId, nextStatus)
        }
    }

    fun setActiveStep(taskId: Long, index: Int) {
        viewModelScope.launch {
            taskRepository.setActiveStep(taskId, index)
        }
    }

    fun startGuidanceForTask(task: AssistantTask) {
        if (task.steps.isEmpty()) {
            feedbackMessage.value = application.getString(R.string.feedback_no_steps_for_guidance)
            return
        }
        guidanceCoordinator.startGuidance(
            task = task,
            settings = uiState.value.settings,
            enableVisualPointer = true,
            enableWrittenGuide = false
        )
    }

    fun startWrittenGuideForTask(task: AssistantTask) {
        if (task.steps.isEmpty()) {
            feedbackMessage.value = application.getString(R.string.feedback_no_steps_for_guidance)
            return
        }
        guidanceCoordinator.startWrittenGuide(
            task = task,
            settings = uiState.value.settings,
            includeVisualPointer = false
        )
    }

    fun startCombinedGuidanceForTask(task: AssistantTask) {
        if (task.steps.isEmpty()) {
            feedbackMessage.value = application.getString(R.string.feedback_no_steps_for_guidance)
            return
        }
        guidanceCoordinator.startWrittenGuide(
            task = task,
            settings = uiState.value.settings,
            includeVisualPointer = true
        )
    }

    fun stopGuidance() {
        guidanceCoordinator.stopGuidance()
    }

    fun nextGuidanceStep() {
        guidanceCoordinator.nextStep()
    }

    fun previousGuidanceStep() {
        guidanceCoordinator.previousStep()
    }

    fun requestAdditionalGuidanceExplanation() {
        guidanceCoordinator.requestAdditionalExplanation()
    }

    fun reportOptionNotFound() {
        guidanceCoordinator.reportOptionNotFound()
    }

    fun setHistoryFilter(filter: TaskHistoryFilter) {
        historyFilter.value = filter
    }

    fun deleteTask(taskId: Long) {
        viewModelScope.launch {
            if (uiState.value.guidanceState.taskId == taskId) {
                guidanceCoordinator.stopGuidance()
            }
            taskRepository.deleteTask(taskId)
            if (selectedTaskId.value == taskId) {
                selectedTaskId.value = null
            }
        }
    }

    fun clearAllTasks() {
        viewModelScope.launch {
            guidanceCoordinator.stopGuidance()
            taskRepository.clearAllTasks()
            selectedTaskId.value = null
        }
    }

    fun refreshPermissions() {
        permissionReadiness.update {
            PermissionHelper.readPermissionReadiness(
                application,
                screenInspectorPort.isServiceConnected.value
            )
        }
        guidanceCoordinator.syncOverlayServiceIfNeeded()
    }

    fun setShowHighlightRing(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setShowHighlightRing(enabled)
            guidanceCoordinator.updateVisualSettings(
                uiState.value.settings.copy(showHighlightRing = enabled)
            )
        }
    }

    fun setAnimateArrow(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setAnimateArrow(enabled)
            guidanceCoordinator.updateVisualSettings(
                uiState.value.settings.copy(animateArrow = enabled)
            )
        }
    }

    fun setHighlightAccent(accent: HighlightAccent) {
        viewModelScope.launch {
            settingsRepository.setHighlightAccent(accent)
            guidanceCoordinator.updateVisualSettings(
                uiState.value.settings.copy(highlightAccent = accent)
            )
        }
    }

    fun setUseDynamicColor(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setUseDynamicColor(enabled)
        }
    }

    fun setEnableScreenExtraction(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setEnableScreenExtraction(enabled)
            guidanceCoordinator.updateVisualSettings(
                uiState.value.settings.copy(enableScreenExtraction = enabled)
            )
        }
    }

    fun setEnableAutoTargetSelection(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setEnableAutoTargetSelection(enabled)
            guidanceCoordinator.updateVisualSettings(
                uiState.value.settings.copy(enableAutoTargetSelection = enabled)
            )
        }
    }

    fun setRequireConfirmationBeforeAutomation(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setRequireConfirmationBeforeAutomation(enabled)
        }
    }

    fun saveGeminiApiKey(apiKey: String) {
        viewModelScope.launch {
            val clean = apiKey.trim()
            settingsRepository.setGeminiApiKey(clean)
            connectionTestSuccess.value = null
            connectionStatusDetail.value = null
            feedbackMessage.value = application.getString(
                if (clean.isNotEmpty()) R.string.feedback_gemini_key_saved
                else R.string.feedback_gemini_key_cleared
            )
        }
    }

    fun testGeminiConnection(rawKeyInput: String) {
        if (isTestingConnection.value) return
        viewModelScope.launch {
            val clean = rawKeyInput.trim()
            if (clean.isNotEmpty() && clean != settingsRepository.currentSettings.geminiApiKey) {
                settingsRepository.setGeminiApiKey(clean)
            }
            isTestingConnection.value = true
            try {
                when (val res = taskPlannerGateway.testConnection(clean.ifEmpty { null })) {
                    is ConnectionTestResult.Success -> {
                        connectionTestSuccess.value = true
                        connectionStatusDetail.value = res.replyText
                        feedbackMessage.value = application.getString(R.string.settings_gemini_status_ready)
                    }
                    is ConnectionTestResult.Failure -> {
                        connectionTestSuccess.value = false
                        connectionStatusDetail.value = res.reason
                        feedbackMessage.value = res.reason
                    }
                }
            } finally {
                isTestingConnection.value = false
            }
        }
    }

    fun saveLocalUserName(name: String) {
        viewModelScope.launch {
            settingsRepository.setLocalUserName(name.trim())
            feedbackMessage.value = application.getString(R.string.feedback_local_name_saved)
        }
    }

    private data class CoreBundle(
        val input: String,
        val tasks: List<AssistantTask>,
        val selectedId: Long?,
        val settings: AssistantSettings,
        val guidance: GuidanceSessionState
    )

    private data class ConnectionBundle(
        val isTesting: Boolean,
        val testSuccess: Boolean?,
        val statusDetail: String?
    )

    private data class MetaBundle(
        val readiness: PermissionReadiness,
        val filter: TaskHistoryFilter,
        val feedback: String?,
        val navigateEvent: Boolean,
        val isPlanningTask: Boolean
    )

    class Factory(
        private val application: Application,
        private val container: AppContainer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return AssistantViewModel(
                application = application,
                taskRepository = container.taskRepository,
                settingsRepository = container.settingsRepository,
                taskPlannerGateway = container.taskPlannerGateway,
                screenInspectorPort = container.screenInspectorPort,
                smartBrowserPort = container.smartBrowserPort,
                automationExecutorPort = container.automationExecutorPort,
                guidanceCoordinator = container.guidanceCoordinator
            ) as T
        }
    }
}
