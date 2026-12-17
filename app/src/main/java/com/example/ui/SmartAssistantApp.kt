package com.example.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.automirrored.outlined.ListAlt
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.service.PermissionHelper
import com.example.ui.components.ActiveGuidanceBanner
import com.example.ui.components.PermissionRationaleDialog
import com.example.ui.screens.AiSettingsScreen
import com.example.ui.screens.CurrentTaskScreen
import com.example.ui.screens.HistoryScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.SmartAssistantTheme

object AssistantRoutes {
    const val ROUTE_HOME = "home"
    const val ROUTE_CURRENT_TASK = "current_task"
    const val ROUTE_HISTORY = "history"
    const val ROUTE_SETTINGS = "settings"
    const val ROUTE_AI_SETTINGS = "ai_settings"
}

private data class NavDestinationItem(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private enum class RationaleType {
    OVERLAY,
    ACCESSIBILITY,
    NOTIFICATIONS
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartAssistantApp(
    viewModel: AssistantViewModel
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    var activeRationale by remember { mutableStateOf<RationaleType?>(null) }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissions()
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshPermissions()
    }

    LaunchedEffect(uiState.feedbackMessage) {
        val message = uiState.feedbackMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.consumeFeedbackMessage()
    }

    LaunchedEffect(uiState.navigateToCurrentTaskEvent) {
        if (uiState.navigateToCurrentTaskEvent) {
            navController.navigate(AssistantRoutes.ROUTE_CURRENT_TASK) {
                popUpTo(navController.graph.findStartDestination().id) {
                    saveState = true
                }
                launchSingleTop = true
                restoreState = true
            }
            viewModel.consumeNavigateToCurrentTaskEvent()
        }
    }

    val destinations = remember {
        listOf(
            NavDestinationItem(
                route = AssistantRoutes.ROUTE_HOME,
                labelRes = R.string.nav_home,
                selectedIcon = Icons.Filled.Home,
                unselectedIcon = Icons.Outlined.Home,
                testTag = "nav_home"
            ),
            NavDestinationItem(
                route = AssistantRoutes.ROUTE_CURRENT_TASK,
                labelRes = R.string.nav_current_task,
                selectedIcon = Icons.AutoMirrored.Filled.ListAlt,
                unselectedIcon = Icons.AutoMirrored.Outlined.ListAlt,
                testTag = "nav_current_task"
            ),
            NavDestinationItem(
                route = AssistantRoutes.ROUTE_HISTORY,
                labelRes = R.string.nav_history,
                selectedIcon = Icons.Filled.History,
                unselectedIcon = Icons.Outlined.History,
                testTag = "nav_history"
            ),
            NavDestinationItem(
                route = AssistantRoutes.ROUTE_SETTINGS,
                labelRes = R.string.nav_settings,
                selectedIcon = Icons.Filled.Settings,
                unselectedIcon = Icons.Outlined.Settings,
                testTag = "nav_settings"
            )
        )
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route ?: AssistantRoutes.ROUTE_HOME

    fun navigateTo(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    SmartAssistantTheme(dynamicColor = uiState.settings.useDynamicColor) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavigationRail = maxWidth >= 600.dp

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                topBar = {
                    val isAiSettingsRoute = currentRoute == AssistantRoutes.ROUTE_AI_SETTINGS
                    TopAppBar(
                        title = {
                            Text(
                                stringResource(
                                    if (isAiSettingsRoute) R.string.settings_gemini_section
                                    else R.string.app_name
                                )
                            )
                        },
                        navigationIcon = {
                            if (isAiSettingsRoute) {
                                IconButton(
                                    onClick = { navController.popBackStack() },
                                    modifier = Modifier.testTag("ai_settings_back_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = stringResource(R.string.nav_home)
                                    )
                                }
                            }
                        },
                        actions = {
                            if (!isAiSettingsRoute) {
                                IconButton(
                                    onClick = {
                                        navController.navigate(AssistantRoutes.ROUTE_AI_SETTINGS) {
                                            launchSingleTop = true
                                        }
                                    },
                                    modifier = Modifier.testTag("topbar_settings_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Settings,
                                        contentDescription = stringResource(R.string.settings_gemini_section)
                                    )
                                }
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors()
                    )
                },
                bottomBar = {
                    if (!useNavigationRail && currentRoute != AssistantRoutes.ROUTE_AI_SETTINGS) {
                        NavigationBar {
                            destinations.forEach { dest ->
                                val selected = currentRoute == dest.route
                                val label = stringResource(dest.labelRes)
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { navigateTo(dest.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = label
                                        )
                                    },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag(dest.testTag)
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useNavigationRail) {
                        NavigationRail {
                            destinations.forEach { dest ->
                                val selected = currentRoute == dest.route
                                val label = stringResource(dest.labelRes)
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { navigateTo(dest.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                            contentDescription = label
                                        )
                                    },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag(dest.testTag)
                                )
                            }
                        }
                    }

                    Column(modifier = Modifier.fillMaxSize()) {
                        ActiveGuidanceBanner(
                            guidanceState = uiState.guidanceState,
                            onStopClick = { viewModel.stopGuidance() }
                        )

                        NavHost(
                            navController = navController,
                            startDestination = AssistantRoutes.ROUTE_HOME,
                            modifier = Modifier.weight(1f)
                        ) {
                            composable(AssistantRoutes.ROUTE_HOME) {
                                HomeScreen(
                                    uiState = uiState,
                                    onRequestChanged = viewModel::onRequestInputChanged,
                                    onSubmitRequest = viewModel::submitRequest,
                                    onSelectSuggestion = viewModel::submitSuggestedRequest,
                                    onOpenCurrentTask = {
                                        navigateTo(AssistantRoutes.ROUTE_CURRENT_TASK)
                                    },
                                    onOpenSettings = {
                                        navController.navigate(AssistantRoutes.ROUTE_AI_SETTINGS) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onRequestOverlayRationale = {
                                        activeRationale = RationaleType.OVERLAY
                                    },
                                    onRequestAccessibilityRationale = {
                                        activeRationale = RationaleType.ACCESSIBILITY
                                    }
                                )
                            }
                            composable(AssistantRoutes.ROUTE_CURRENT_TASK) {
                                CurrentTaskScreen(
                                    uiState = uiState,
                                    onGoHome = { navigateTo(AssistantRoutes.ROUTE_HOME) },
                                    onAddManualStep = viewModel::addManualStep,
                                    onUpdateTaskStatus = viewModel::updateTaskStatus,
                                    onToggleStepCompleted = viewModel::toggleStepCompleted,
                                    onSelectActiveStep = viewModel::setActiveStep,
                                    onStartGuidance = viewModel::startGuidanceForTask,
                                    onStartWrittenGuide = viewModel::startWrittenGuideForTask,
                                    onStartCombinedGuidance = viewModel::startCombinedGuidanceForTask,
                                    onStopGuidance = viewModel::stopGuidance,
                                    onNextGuidanceStep = viewModel::nextGuidanceStep,
                                    onPreviousGuidanceStep = viewModel::previousGuidanceStep,
                                    onRequestExtraGuidanceInfo = viewModel::requestAdditionalGuidanceExplanation,
                                    onReportOptionNotFound = viewModel::reportOptionNotFound,
                                    onRequestOverlayRationale = {
                                        activeRationale = RationaleType.OVERLAY
                                    },
                                    onOpenSettings = {
                                        navigateTo(AssistantRoutes.ROUTE_SETTINGS)
                                    },
                                    onOpenAiSettings = {
                                        navController.navigate(AssistantRoutes.ROUTE_AI_SETTINGS) {
                                            launchSingleTop = true
                                        }
                                    },
                                    onRetryAiPlan = viewModel::retryAiPlanning
                                )
                            }
                            composable(AssistantRoutes.ROUTE_HISTORY) {
                                HistoryScreen(
                                    uiState = uiState,
                                    onFilterChanged = viewModel::setHistoryFilter,
                                    onOpenTask = { taskId ->
                                        viewModel.selectTask(taskId)
                                        navigateTo(AssistantRoutes.ROUTE_CURRENT_TASK)
                                    },
                                    onDeleteTask = viewModel::deleteTask
                                )
                            }
                            composable(AssistantRoutes.ROUTE_SETTINGS) {
                                SettingsScreen(
                                    uiState = uiState,
                                    onRequestOverlayRationale = {
                                        activeRationale = RationaleType.OVERLAY
                                    },
                                    onRequestAccessibilityRationale = {
                                        activeRationale = RationaleType.ACCESSIBILITY
                                    },
                                    onRequestNotificationRationale = {
                                        activeRationale = RationaleType.NOTIFICATIONS
                                    },
                                    onSetShowHighlightRing = viewModel::setShowHighlightRing,
                                    onSetAnimateArrow = viewModel::setAnimateArrow,
                                    onSetHighlightAccent = viewModel::setHighlightAccent,
                                    onSetUseDynamicColor = viewModel::setUseDynamicColor,
                                    onSetEnableScreenExtraction = viewModel::setEnableScreenExtraction,
                                    onSetEnableAutoTargetSelection = viewModel::setEnableAutoTargetSelection,
                                    onSaveGeminiApiKey = viewModel::saveGeminiApiKey,
                                    onTestConnection = viewModel::testGeminiConnection,
                                    onSaveLocalUserName = viewModel::saveLocalUserName,
                                    onClearAllHistory = viewModel::clearAllTasks
                                )
                            }
                            composable(AssistantRoutes.ROUTE_AI_SETTINGS) {
                                AiSettingsScreen(
                                    uiState = uiState,
                                    onSaveGeminiApiKey = viewModel::saveGeminiApiKey,
                                    onTestConnection = viewModel::testGeminiConnection,
                                    onSaveLocalUserName = viewModel::saveLocalUserName
                                )
                            }
                        }
                    }
                }
            }

            when (activeRationale) {
                RationaleType.OVERLAY -> {
                    PermissionRationaleDialog(
                        title = stringResource(R.string.overlay_rationale_title),
                        body = stringResource(R.string.overlay_rationale_body),
                        confirmLabel = stringResource(R.string.proceed_to_system_settings),
                        onConfirm = {
                            activeRationale = null
                            runCatching {
                                context.startActivity(PermissionHelper.createOverlaySettingsIntent(context))
                            }.onFailure {
                                context.startActivity(PermissionHelper.createFallbackOverlaySettingsIntent())
                            }
                        },
                        onDismiss = { activeRationale = null }
                    )
                }
                RationaleType.ACCESSIBILITY -> {
                    PermissionRationaleDialog(
                        title = stringResource(R.string.accessibility_rationale_title),
                        body = stringResource(R.string.accessibility_rationale_body),
                        confirmLabel = stringResource(R.string.proceed_to_system_settings),
                        onConfirm = {
                            activeRationale = null
                            context.startActivity(PermissionHelper.createAccessibilitySettingsIntent())
                        },
                        onDismiss = { activeRationale = null }
                    )
                }
                RationaleType.NOTIFICATIONS -> {
                    PermissionRationaleDialog(
                        title = stringResource(R.string.notifications_rationale_title),
                        body = stringResource(R.string.notifications_rationale_body),
                        confirmLabel = stringResource(R.string.allow_notifications_button),
                        onConfirm = {
                            activeRationale = null
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onDismiss = { activeRationale = null }
                    )
                }
                null -> Unit
            }
        }
    }
}
