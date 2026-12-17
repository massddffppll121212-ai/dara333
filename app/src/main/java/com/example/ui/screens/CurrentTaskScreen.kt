package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.automirrored.filled.Assignment
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.AssistantTask
import com.example.domain.model.StepStatus
import com.example.domain.model.TaskStatus
import com.example.domain.model.TaskStep
import com.example.ui.AssistantUiState
import com.example.ui.components.AddManualStepDialog
import com.example.ui.components.InAppGuidanceCard
import com.example.ui.components.TaskStatusBadge
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldSuccess

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CurrentTaskScreen(
    uiState: AssistantUiState,
    onGoHome: () -> Unit,
    onAddManualStep: (taskId: Long, title: String, instruction: String, targetHint: String?) -> Unit,
    onUpdateTaskStatus: (taskId: Long, status: TaskStatus) -> Unit,
    onToggleStepCompleted: (taskId: Long, stepId: Long, currentStatus: StepStatus) -> Unit,
    onSelectActiveStep: (taskId: Long, index: Int) -> Unit,
    onStartGuidance: (AssistantTask) -> Unit,
    onStartWrittenGuide: (AssistantTask) -> Unit,
    onStartCombinedGuidance: (AssistantTask) -> Unit,
    onStopGuidance: () -> Unit,
    onNextGuidanceStep: () -> Unit,
    onPreviousGuidanceStep: () -> Unit,
    onRequestExtraGuidanceInfo: () -> Unit,
    onReportOptionNotFound: () -> Unit,
    onRequestOverlayRationale: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAiSettings: () -> Unit = onOpenSettings,
    onRetryAiPlan: (AssistantTask) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var showAddStepDialog by remember { mutableStateOf(false) }
    val task = uiState.selectedTask

    if (task == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier.widthIn(max = 420.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Assignment,
                    contentDescription = stringResource(R.string.no_active_task_title),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(64.dp)
                )
                Text(
                    text = stringResource(R.string.no_active_task_title),
                    style = MaterialTheme.typography.titleLarge,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = stringResource(R.string.no_active_task_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(4.dp))
                Button(
                    onClick = onGoHome,
                    modifier = Modifier.testTag("empty_task_go_home_button")
                ) {
                    Text(stringResource(R.string.go_to_home_button))
                }
            }
        }
        return
    }

    val isGuidanceActiveForThisTask =
        uiState.guidanceState.isActive && uiState.guidanceState.taskId == task.id

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp)
                .testTag("current_task_list"),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item { Spacer(modifier = Modifier.height(4.dp)) }

            // Current Task Summary & Status Controls
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.current_task_title),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                            TaskStatusBadge(
                                status = task.status,
                                isAiConfigured = uiState.isAiConfigured,
                                hasErrorNote = !task.aiStatusNote.isNullOrBlank() && task.steps.isEmpty()
                            )
                        }

                        Text(
                            text = task.userRequest,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )

                        if (!task.aiStatusNote.isNullOrBlank()) {
                            val isErrorNote = task.steps.isEmpty()
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = if (isErrorNote) {
                                    MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    if (!isErrorNote) {
                                        Text(
                                            text = stringResource(R.string.gemini_reply_bubble_title),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    Text(
                                        text = task.aiStatusNote,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = if (isErrorNote) {
                                            MaterialTheme.colorScheme.onErrorContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                        modifier = Modifier.testTag("gemini_reply_bubble")
                                    )
                                }
                            }
                        }

                        // Guidance Methods Section ("وسائل الإرشاد" - 3 explicit modes + settings link)
                        Text(
                            text = stringResource(R.string.guidance_methods_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )

                        fun launchWithOverlayCheck(action: () -> Unit) {
                            action()
                            if (!uiState.permissionReadiness.canDrawOverlays && task.steps.isNotEmpty()) {
                                onRequestOverlayRationale()
                            }
                        }

                        // Method 1: Visual Pointer & Ring (or Stop active guidance)
                        if (isGuidanceActiveForThisTask) {
                            Button(
                                onClick = onStopGuidance,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("toggle_guidance_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.StopCircle,
                                    contentDescription = stringResource(R.string.stop_floating_guidance)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.stop_floating_guidance))
                            }
                        } else {
                            Button(
                                onClick = { launchWithOverlayCheck { onStartGuidance(task) } },
                                enabled = task.steps.isNotEmpty(),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("toggle_guidance_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.TouchApp,
                                    contentDescription = stringResource(R.string.start_floating_guidance)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(stringResource(R.string.start_floating_guidance))
                            }
                        }

                        // Method 2: Combined (Arrow + Ring + Written Smart Guide) & Method 3: "المساعد الكتابي"
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilledTonalButton(
                                onClick = { launchWithOverlayCheck { onStartCombinedGuidance(task) } },
                                enabled = task.steps.isNotEmpty(),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("combined_guidance_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Layers,
                                    contentDescription = stringResource(R.string.combined_guidance_button),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.combined_guidance_button))
                            }

                            FilledTonalButton(
                                onClick = { launchWithOverlayCheck { onStartWrittenGuide(task) } },
                                enabled = task.steps.isNotEmpty(),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("written_guide_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Chat,
                                    contentDescription = stringResource(R.string.written_guide_button),
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.written_guide_button))
                            }
                        }

                        // Quick link to screen extraction & auto target selection settings
                        OutlinedButton(
                            onClick = onOpenSettings,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("guidance_settings_link")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = stringResource(R.string.guidance_mode_settings_link),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.guidance_mode_settings_link))
                        }

                        // Task Lifecycle Status Actions
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (task.status == TaskStatus.PAUSED) {
                                FilledTonalButton(
                                    onClick = { onUpdateTaskStatus(task.id, TaskStatus.IN_PROGRESS) },
                                    modifier = Modifier.testTag("resume_task_button")
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(stringResource(R.string.resume_task))
                                }
                            } else if (task.status != TaskStatus.COMPLETED && task.status != TaskStatus.CANCELLED) {
                                OutlinedButton(
                                    onClick = { onUpdateTaskStatus(task.id, TaskStatus.PAUSED) },
                                    modifier = Modifier.testTag("pause_task_button")
                                ) {
                                    Icon(Icons.Default.PauseCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(stringResource(R.string.mark_task_paused))
                                }
                            }

                            if (task.status != TaskStatus.COMPLETED) {
                                FilledTonalButton(
                                    onClick = { onUpdateTaskStatus(task.id, TaskStatus.COMPLETED) },
                                    modifier = Modifier.testTag("complete_task_button")
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(stringResource(R.string.mark_task_completed))
                                }
                            }

                            if (task.status != TaskStatus.CANCELLED && task.status != TaskStatus.COMPLETED) {
                                OutlinedButton(
                                    onClick = { onUpdateTaskStatus(task.id, TaskStatus.CANCELLED) },
                                    modifier = Modifier.testTag("cancel_task_button")
                                ) {
                                    Icon(Icons.Default.Cancel, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(stringResource(R.string.cancel_task))
                                }
                            }
                        }
                    }
                }
            }

            // Active Guidance Session Synced Preview Card
            if (isGuidanceActiveForThisTask) {
                item {
                    InAppGuidanceCard(
                        guidanceState = uiState.guidanceState,
                        onNext = onNextGuidanceStep,
                        onPrevious = onPreviousGuidanceStep,
                        onStop = onStopGuidance,
                        onRequestMoreInfo = onRequestExtraGuidanceInfo,
                        onReportNotFound = onReportOptionNotFound
                    )
                }
            }

            // Ordered Steps Section Header
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.task_steps_section_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    FilledTonalButton(
                        onClick = { showAddStepDialog = true },
                        modifier = Modifier.testTag("add_step_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = stringResource(R.string.add_manual_step_button),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.add_manual_step_button))
                    }
                }
            }

            if (task.steps.isEmpty()) {
                item {
                    OutlinedCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.no_steps_title),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = stringResource(R.string.no_steps_body),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (uiState.isAiConfigured) {
                                Spacer(modifier = Modifier.height(4.dp))
                                FilledTonalButton(
                                    onClick = { onRetryAiPlan(task) },
                                    enabled = !uiState.isPlanningTask,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("retry_ai_plan_button")
                                ) {
                                    if (uiState.isPlanningTask) {
                                        androidx.compose.material3.CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(stringResource(R.string.planning_task_loading))
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = stringResource(R.string.retry_ai_plan_button),
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(stringResource(R.string.retry_ai_plan_button))
                                    }
                                }
                            } else {
                                Spacer(modifier = Modifier.height(4.dp))
                                FilledTonalButton(
                                    onClick = onOpenAiSettings,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("current_task_open_settings_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Settings,
                                        contentDescription = stringResource(R.string.open_settings_button),
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.task_status_missing_gemini_key))
                                }
                            }
                        }
                    }
                }
            } else {
                itemsIndexed(task.steps, key = { _, item -> item.id }) { index, step ->
                    StepCardItem(
                        index = index,
                        total = task.steps.size,
                        step = step,
                        onToggleComplete = {
                            onToggleStepCompleted(task.id, step.id, step.status)
                        },
                        onSelectAsCurrent = {
                            onSelectActiveStep(task.id, index)
                        }
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(72.dp)) }
        }
    }

    if (showAddStepDialog) {
        AddManualStepDialog(
            onSave = { title, instruction, targetHint ->
                onAddManualStep(task.id, title, instruction, targetHint)
                showAddStepDialog = false
            },
            onDismiss = { showAddStepDialog = false }
        )
    }
}

@Composable
private fun StepCardItem(
    index: Int,
    total: Int,
    step: TaskStep,
    onToggleComplete: () -> Unit,
    onSelectAsCurrent: () -> Unit
) {
    val isActive = step.status == StepStatus.ACTIVE
    val isCompleted = step.status == StepStatus.COMPLETED

    OutlinedCard(
        onClick = onSelectAsCurrent,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("step_card_$index"),
        border = BorderStroke(
            width = if (isActive) 2.dp else 1.dp,
            color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        ),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (isActive) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            IconButton(
                onClick = onToggleComplete,
                modifier = Modifier.testTag("step_toggle_button_$index")
            ) {
                Icon(
                    imageVector = if (isCompleted) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    contentDescription = step.title,
                    tint = if (isCompleted) EmeraldSuccess else MaterialTheme.colorScheme.primary
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.step_number_format, index + 1, total),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = when (step.status) {
                            StepStatus.ACTIVE -> MaterialTheme.colorScheme.primaryContainer
                            StepStatus.COMPLETED -> EmeraldContainer
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        }
                    ) {
                        Text(
                            text = stringResource(
                                when (step.status) {
                                    StepStatus.ACTIVE -> R.string.step_status_active
                                    StepStatus.COMPLETED -> R.string.step_status_completed
                                    StepStatus.SKIPPED -> R.string.step_status_skipped
                                    StepStatus.PENDING -> R.string.step_status_pending
                                }
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = when (step.status) {
                                StepStatus.ACTIVE -> MaterialTheme.colorScheme.onPrimaryContainer
                                StepStatus.COMPLETED -> EmeraldSuccess
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                Text(
                    text = step.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = step.instruction,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (!step.targetHint.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.TouchApp,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = step.targetHint,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
            }
        }
    }
}
