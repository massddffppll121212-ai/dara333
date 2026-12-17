package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.example.R
import com.example.domain.model.GuidanceSessionState
import com.example.domain.model.TaskStatus
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldSuccess

@Composable
fun TaskStatusBadge(
    status: TaskStatus,
    modifier: Modifier = Modifier,
    isAiConfigured: Boolean = true,
    hasErrorNote: Boolean = false
) {
    val (label, containerColor, contentColor) = when (status) {
        TaskStatus.AWAITING_AI_PLAN -> Triple(
            stringResource(
                when {
                    !isAiConfigured -> R.string.task_status_missing_gemini_key
                    hasErrorNote -> R.string.task_status_ai_failed
                    else -> R.string.task_status_awaiting_ai
                }
            ),
            if (hasErrorNote || !isAiConfigured) MaterialTheme.colorScheme.errorContainer
            else MaterialTheme.colorScheme.tertiaryContainer,
            if (hasErrorNote || !isAiConfigured) MaterialTheme.colorScheme.onErrorContainer
            else MaterialTheme.colorScheme.onTertiaryContainer
        )
        TaskStatus.READY -> Triple(
            stringResource(R.string.task_status_ready),
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer
        )
        TaskStatus.IN_PROGRESS -> Triple(
            stringResource(R.string.task_status_in_progress),
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer
        )
        TaskStatus.PAUSED -> Triple(
            stringResource(R.string.task_status_paused),
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
        TaskStatus.COMPLETED -> Triple(
            stringResource(R.string.task_status_completed),
            EmeraldContainer,
            EmeraldSuccess
        )
        TaskStatus.CANCELLED -> Triple(
            stringResource(R.string.task_status_cancelled),
            MaterialTheme.colorScheme.errorContainer,
            MaterialTheme.colorScheme.error
        )
    }

    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = containerColor
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

@Composable
fun ActiveGuidanceBanner(
    guidanceState: GuidanceSessionState,
    onStopClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(visible = guidanceState.isActive) {
        Card(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.errorContainer
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(
                            if (guidanceState.isOverlayServiceRunning) {
                                R.string.active_guidance_banner_title
                            } else {
                                R.string.active_guidance_banner_preview_title
                            }
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(
                            if (guidanceState.isOverlayServiceRunning) {
                                R.string.active_guidance_banner_subtitle
                            } else {
                                R.string.active_guidance_banner_preview_subtitle
                            }
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Button(
                    onClick = onStopClick,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("emergency_stop_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.StopCircle,
                        contentDescription = stringResource(R.string.emergency_stop_assistant),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.guidance_stop))
                }
            }
        }
    }
}

@Composable
fun InAppGuidanceCard(
    guidanceState: GuidanceSessionState,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onStop: () -> Unit,
    onRequestMoreInfo: () -> Unit,
    onReportNotFound: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val step = guidanceState.currentStep ?: return
    val infiniteTransition = rememberInfiniteTransition(label = "guidance_preview")
    val pulse by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )
    val arrowBounce by infiniteTransition.animateFloat(
        initialValue = -6f,
        targetValue = 6f,
        animationSpec = infiniteRepeatable(
            animation = tween(700),
            repeatMode = RepeatMode.Reverse
        ),
        label = "bounce"
    )

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = when {
                        guidanceState.isWrittenGuideEnabled && guidanceState.isVisualPointerEnabled ->
                            stringResource(R.string.floating_mode_combined_badge)
                        guidanceState.isWrittenGuideEnabled ->
                            stringResource(R.string.written_guide_button)
                        else -> stringResource(R.string.guidance_preview_title)
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Text(
                        text = stringResource(
                            R.string.step_number_format,
                            guidanceState.currentStepIndex + 1,
                            guidanceState.totalSteps
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            if (guidanceState.isVisualPointerEnabled) {
                Spacer(modifier = Modifier.height(12.dp))

                // Animated visual preview of the floating arrow and glowing highlight ring
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val accentColor = Color(guidanceState.highlightColorInt)
                    Canvas(modifier = Modifier.fillMaxWidth().height(110.dp)) {
                        val cx = size.width / 2f
                        val cy = size.height * 0.68f
                        val ringRadius = 24.dp.toPx()

                        if (guidanceState.showHighlightRing) {
                            drawCircle(
                                color = accentColor.copy(alpha = 0.28f * (1f - pulse * 0.4f)),
                                radius = ringRadius + pulse * 8.dp.toPx(),
                                center = Offset(cx, cy),
                                style = Stroke(width = 7.dp.toPx())
                            )
                            drawCircle(
                                color = accentColor,
                                radius = ringRadius,
                                center = Offset(cx, cy),
                                style = Stroke(width = 3.dp.toPx())
                            )
                        }

                        val bouncePx = if (guidanceState.animateArrow) arrowBounce.dp.toPx() else 0f
                        val tipY = cy - ringRadius - 10.dp.toPx() + bouncePx
                        val arrowH = 28.dp.toPx()
                        val halfW = 12.dp.toPx()

                        val path = Path().apply {
                            moveTo(cx, tipY)
                            lineTo(cx - halfW, tipY - arrowH * 0.55f)
                            lineTo(cx - halfW * 0.35f, tipY - arrowH * 0.55f)
                            lineTo(cx - halfW * 0.35f, tipY - arrowH)
                            lineTo(cx + halfW * 0.35f, tipY - arrowH)
                            lineTo(cx + halfW * 0.35f, tipY - arrowH * 0.55f)
                            lineTo(cx + halfW, tipY - arrowH * 0.55f)
                            close()
                        }
                        drawPath(path = path, color = accentColor)
                    }
                }
            } else {
                Spacer(modifier = Modifier.height(10.dp))
            }

            val contextSummary = when {
                guidanceState.isEvaluatingScreen -> stringResource(R.string.screen_evaluating_label)
                !guidanceState.matchedElementLabel.isNullOrBlank() ->
                    stringResource(R.string.matched_element_format, guidanceState.matchedElementLabel)
                !guidanceState.screenEvaluationNote.isNullOrBlank() -> guidanceState.screenEvaluationNote
                else -> null
            }
            if (!contextSummary.isNullOrBlank()) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = contextSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier
                            .padding(10.dp)
                            .testTag("inapp_screen_context_note")
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
            }

            Text(
                text = step.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = guidanceState.adaptiveInstructionOverride?.takeIf { it.isNotBlank() }
                    ?: step.instruction,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val extraDisplay = if (guidanceState.isExplanationLoading) {
                stringResource(R.string.loading_ai_guidance)
            } else {
                guidanceState.extraExplanationFeedback
            }
            if (!extraDisplay.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.tertiaryContainer
                ) {
                    Text(
                        text = extraDisplay,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = onPrevious,
                    enabled = guidanceState.canGoPrevious,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("guidance_prev_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = stringResource(R.string.guidance_previous),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.guidance_previous))
                }
                Button(
                    onClick = onNext,
                    enabled = guidanceState.canGoNext,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("guidance_next_button")
                ) {
                    Text(stringResource(R.string.guidance_next))
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.guidance_next),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilledTonalButton(
                    onClick = onRequestMoreInfo,
                    enabled = !guidanceState.isExplanationLoading,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("guidance_more_info_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.HelpOutline,
                        contentDescription = stringResource(R.string.guidance_more_info),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(stringResource(R.string.guidance_more_info))
                }
                OutlinedButton(
                    onClick = onReportNotFound,
                    enabled = !guidanceState.isExplanationLoading,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("guidance_not_found_button")
                ) {
                    Text(stringResource(R.string.guidance_option_not_found))
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            FilledTonalButton(
                onClick = onStop,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("guidance_stop_button")
            ) {
                Icon(
                    imageVector = Icons.Default.StopCircle,
                    contentDescription = stringResource(R.string.guidance_stop),
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(stringResource(R.string.guidance_stop))
            }
        }
    }
}

@Composable
fun PermissionRationaleDialog(
    title: String,
    body: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                modifier = Modifier.testTag("rationale_confirm_button")
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("rationale_dismiss_button")
            ) {
                Text(stringResource(R.string.cancel_button))
            }
        }
    )
}

@Composable
fun AddManualStepDialog(
    onSave: (title: String, instruction: String, targetHint: String?) -> Unit,
    onDismiss: () -> Unit
) {
    var title by remember { mutableStateOf("") }
    var instruction by remember { mutableStateOf("") }
    var targetHint by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .padding(horizontal = 24.dp)
            .widthIn(max = 480.dp),
        title = {
            Text(
                text = stringResource(R.string.add_manual_step_button),
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.step_title_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manual_step_title_input")
                )
                OutlinedTextField(
                    value = instruction,
                    onValueChange = { instruction = it },
                    label = { Text(stringResource(R.string.step_description_label)) },
                    minLines = 2,
                    maxLines = 4,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manual_step_instruction_input")
                )
                OutlinedTextField(
                    value = targetHint,
                    onValueChange = { targetHint = it },
                    label = { Text(stringResource(R.string.step_target_hint_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manual_step_hint_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onSave(title.trim(), instruction.trim(), targetHint.trim().ifBlank { null })
                },
                enabled = title.isNotBlank() && instruction.isNotBlank(),
                modifier = Modifier.testTag("save_manual_step_button")
            ) {
                Text(stringResource(R.string.save_step_button))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel_button))
            }
        }
    )
}
