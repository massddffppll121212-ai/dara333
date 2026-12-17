package com.example.ui.screens

import android.os.Build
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.HighlightAccent
import com.example.ui.AssistantUiState
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldSuccess

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    uiState: AssistantUiState,
    onRequestOverlayRationale: () -> Unit,
    onRequestAccessibilityRationale: () -> Unit,
    onRequestNotificationRationale: () -> Unit,
    onSetShowHighlightRing: (Boolean) -> Unit,
    onSetAnimateArrow: (Boolean) -> Unit,
    onSetHighlightAccent: (HighlightAccent) -> Unit,
    onSetUseDynamicColor: (Boolean) -> Unit,
    onSetEnableScreenExtraction: (Boolean) -> Unit,
    onSetEnableAutoTargetSelection: (Boolean) -> Unit,
    onSaveGeminiApiKey: (String) -> Unit = {},
    onTestConnection: (String) -> Unit = {},
    onSaveLocalUserName: (String) -> Unit = {},
    onClearAllHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showClearConfirm by remember { mutableStateOf(false) }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 600.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = stringResource(R.string.settings_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )

            AiConnectionSettingsCard(
                uiState = uiState,
                onSaveGeminiApiKey = onSaveGeminiApiKey,
                onTestConnection = onTestConnection,
                onSaveLocalUserName = onSaveLocalUserName
            )

            // Permissions & Transparency
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_permissions_section),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    PermissionItemRow(
                        title = stringResource(R.string.overlay_permission_title),
                        description = stringResource(R.string.settings_overlay_desc),
                        isGranted = uiState.permissionReadiness.canDrawOverlays,
                        onReviewClick = onRequestOverlayRationale,
                        testTag = "settings_overlay_button"
                    )

                    HorizontalDivider()

                    PermissionItemRow(
                        title = stringResource(R.string.accessibility_service_title),
                        description = stringResource(R.string.settings_accessibility_desc),
                        isGranted = uiState.permissionReadiness.isAccessibilityEnabled,
                        onReviewClick = onRequestAccessibilityRationale,
                        testTag = "settings_accessibility_button"
                    )

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        HorizontalDivider()
                        PermissionItemRow(
                            title = stringResource(R.string.notifications_rationale_title),
                            description = stringResource(R.string.notifications_rationale_body),
                            isGranted = uiState.permissionReadiness.notificationsGranted,
                            onReviewClick = onRequestNotificationRationale,
                            testTag = "settings_notifications_button"
                        )
                    }
                }
            }

            // Visual Guidance Settings
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_guidance_section),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    SettingToggleRow(
                        label = stringResource(R.string.settings_enable_screen_extraction),
                        subtitle = stringResource(R.string.settings_enable_screen_extraction_desc),
                        checked = uiState.settings.enableScreenExtraction,
                        onCheckedChange = onSetEnableScreenExtraction,
                        testTag = "switch_screen_extraction"
                    )

                    SettingToggleRow(
                        label = stringResource(R.string.settings_auto_target_selection),
                        subtitle = stringResource(R.string.settings_auto_target_selection_desc),
                        checked = uiState.settings.enableAutoTargetSelection,
                        enabled = uiState.settings.enableScreenExtraction,
                        onCheckedChange = onSetEnableAutoTargetSelection,
                        testTag = "switch_auto_target_selection"
                    )

                    HorizontalDivider()

                    SettingToggleRow(
                        label = stringResource(R.string.settings_show_highlight_ring),
                        checked = uiState.settings.showHighlightRing,
                        onCheckedChange = onSetShowHighlightRing,
                        testTag = "switch_highlight_ring"
                    )

                    SettingToggleRow(
                        label = stringResource(R.string.settings_animate_arrow),
                        checked = uiState.settings.animateArrow,
                        onCheckedChange = onSetAnimateArrow,
                        testTag = "switch_animate_arrow"
                    )

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        SettingToggleRow(
                            label = "استخدام ألوان النظام الديناميكية",
                            checked = uiState.settings.useDynamicColor,
                            onCheckedChange = onSetUseDynamicColor,
                            testTag = "switch_dynamic_color"
                        )
                    }

                    Text(
                        text = stringResource(R.string.settings_highlight_color_label),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AccentChip(
                            label = "كهرماني",
                            selected = uiState.settings.highlightAccent == HighlightAccent.AMBER,
                            onClick = { onSetHighlightAccent(HighlightAccent.AMBER) },
                            testTag = "accent_amber_chip"
                        )
                        AccentChip(
                            label = "تركوازي",
                            selected = uiState.settings.highlightAccent == HighlightAccent.TEAL,
                            onClick = { onSetHighlightAccent(HighlightAccent.TEAL) },
                            testTag = "accent_teal_chip"
                        )
                        AccentChip(
                            label = "أزرق سماوي",
                            selected = uiState.settings.highlightAccent == HighlightAccent.CYAN,
                            onClick = { onSetHighlightAccent(HighlightAccent.CYAN) },
                            testTag = "accent_cyan_chip"
                        )
                    }
                }
            }

            // Extensible Architecture Readiness
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_future_modules_section),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    ModulePortRow(
                        title = stringResource(R.string.settings_ai_gateway_label),
                        isReady = uiState.isAiConfigured
                    )
                    ModulePortRow(
                        title = stringResource(R.string.settings_smart_browser_label),
                        isReady = uiState.isSmartBrowserAvailable
                    )
                    ModulePortRow(
                        title = stringResource(R.string.settings_automation_label),
                        isReady = uiState.isAutomationSupported
                    )
                }
            }

            // Privacy & Safety
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = stringResource(R.string.settings_privacy_section),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stringResource(R.string.settings_privacy_section),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = stringResource(R.string.settings_privacy_summary),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(
                        onClick = { showClearConfirm = true },
                        colors = ButtonDefaults.outlinedButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("clear_history_button")
                    ) {
                        Icon(Icons.Default.DeleteForever, contentDescription = null)
                        Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                        Text(stringResource(R.string.clear_history_button))
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text(stringResource(R.string.clear_history_button)) },
            text = { Text("سيتم حذف جميع المهام والخطوات المحفوظة محلياً نهائياً.") },
            confirmButton = {
                Button(
                    onClick = {
                        onClearAllHistory()
                        showClearConfirm = false
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text("تأكيد المسح")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(stringResource(R.string.cancel_button))
                }
            }
        )
    }
}

@Composable
private fun PermissionItemRow(
    title: String,
    description: String,
    isGranted: Boolean,
    onReviewClick: () -> Unit,
    testTag: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Surface(
                shape = MaterialTheme.shapes.small,
                color = if (isGranted) EmeraldContainer else MaterialTheme.colorScheme.surfaceVariant
            ) {
                Text(
                    text = stringResource(
                        if (isGranted) R.string.status_enabled else R.string.status_disabled
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isGranted) EmeraldSuccess else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        FilledTonalButton(
            onClick = onReviewClick,
            modifier = Modifier.testTag(testTag)
        ) {
            Text(stringResource(R.string.action_review_enable))
        }
    }
}

@Composable
private fun SettingToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
    subtitle: String? = null,
    enabled: Boolean = true
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun AccentChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        modifier = Modifier.testTag(testTag)
    )
}

@Composable
private fun ModulePortRow(
    title: String,
    isReady: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.weight(1f)
        )
        Surface(
            shape = MaterialTheme.shapes.small,
            color = if (isReady) EmeraldContainer else MaterialTheme.colorScheme.secondaryContainer
        ) {
            Text(
                text = if (isReady) stringResource(R.string.status_enabled)
                else stringResource(R.string.module_status_ready_interface),
                style = MaterialTheme.typography.labelSmall,
                color = if (isReady) EmeraldSuccess else MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}
