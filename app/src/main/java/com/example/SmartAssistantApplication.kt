package com.example

import android.app.Application
import com.example.ai.DirectGeminiPlannerGateway
import com.example.data.local.AssistantDatabase
import com.example.data.repository.RoomTaskRepository
import com.example.data.repository.SettingsRepository
import com.example.data.repository.SharedPreferencesSettingsRepository
import com.example.data.repository.TaskRepository
import com.example.domain.port.AutomationExecutorPort
import com.example.domain.port.ScreenInspectorPort
import com.example.domain.port.SmartBrowserPort
import com.example.domain.port.TaskPlannerGateway
import com.example.domain.port.UnconfiguredAutomationExecutorPort
import com.example.domain.port.UnconfiguredSmartBrowserPort
import com.example.service.AssistantAccessibilityService
import com.example.service.GuidanceSessionCoordinator

class AppContainer(application: Application) {
    private val database: AssistantDatabase by lazy {
        AssistantDatabase.getInstance(application)
    }

    val taskRepository: TaskRepository by lazy {
        RoomTaskRepository(database.taskDao())
    }

    val settingsRepository: SettingsRepository by lazy {
        SharedPreferencesSettingsRepository(application)
    }

    var taskPlannerGateway: TaskPlannerGateway = DirectGeminiPlannerGateway {
        settingsRepository.currentSettings.geminiApiKey
    }
        internal set

    fun setPlannerGatewayForTesting(gateway: TaskPlannerGateway) {
        taskPlannerGateway = gateway
        guidanceCoordinator.updatePlannerGatewayForTesting(gateway)
    }

    val screenInspectorPort: ScreenInspectorPort by lazy {
        AssistantAccessibilityService.inspectorPort
    }

    val smartBrowserPort: SmartBrowserPort by lazy {
        UnconfiguredSmartBrowserPort()
    }

    val automationExecutorPort: AutomationExecutorPort by lazy {
        UnconfiguredAutomationExecutorPort()
    }

    val guidanceCoordinator: GuidanceSessionCoordinator by lazy {
        GuidanceSessionCoordinator(
            context = application,
            taskRepository = taskRepository,
            taskPlannerGateway = taskPlannerGateway,
            screenInspectorPort = screenInspectorPort
        )
    }
}

class SmartAssistantApplication : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
