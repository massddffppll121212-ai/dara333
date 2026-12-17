package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.AssistantUiState
import com.example.ui.theme.EmeraldContainer
import com.example.ui.theme.EmeraldSuccess

@Composable
fun AiSettingsScreen(
    uiState: AssistantUiState,
    onSaveGeminiApiKey: (String) -> Unit,
    onTestConnection: (String) -> Unit,
    onSaveLocalUserName: (String) -> Unit,
    modifier: Modifier = Modifier
) {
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
            AiConnectionSettingsCard(
                uiState = uiState,
                onSaveGeminiApiKey = onSaveGeminiApiKey,
                onTestConnection = onTestConnection,
                onSaveLocalUserName = onSaveLocalUserName
            )
            Spacer(modifier = Modifier.height(16.dp))
        }
    }
}

@Composable
fun AiConnectionSettingsCard(
    uiState: AssistantUiState,
    onSaveGeminiApiKey: (String) -> Unit,
    onTestConnection: (String) -> Unit,
    onSaveLocalUserName: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var apiKeyDraft by remember(uiState.settings.geminiApiKey) {
        mutableStateOf(uiState.settings.geminiApiKey)
    }
    var showApiKey by remember { mutableStateOf(false) }
    var localNameDraft by remember(uiState.settings.localUserName) {
        mutableStateOf(uiState.settings.localUserName)
    }

    val isConnectedStatus = when {
        uiState.isTestingConnection -> false
        uiState.connectionTestSuccess == true -> true
        uiState.connectionTestSuccess == false -> false
        else -> uiState.isAiConfigured
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Key,
                        contentDescription = stringResource(R.string.settings_gemini_section),
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.settings_gemini_section),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = when {
                        uiState.isTestingConnection -> MaterialTheme.colorScheme.secondaryContainer
                        isConnectedStatus -> EmeraldContainer
                        else -> MaterialTheme.colorScheme.errorContainer
                    }
                ) {
                    Text(
                        text = when {
                            uiState.isTestingConnection -> stringResource(R.string.settings_gemini_testing_label)
                            isConnectedStatus -> stringResource(R.string.settings_gemini_status_ready)
                            else -> stringResource(R.string.settings_gemini_status_missing)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = when {
                            uiState.isTestingConnection -> MaterialTheme.colorScheme.onSecondaryContainer
                            isConnectedStatus -> EmeraldSuccess
                            else -> MaterialTheme.colorScheme.onErrorContainer
                        },
                        modifier = Modifier
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                            .testTag("gemini_connection_status_text")
                    )
                }
            }

            if (!uiState.connectionStatusDetail.isNullOrBlank()) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (uiState.connectionTestSuccess == true) {
                        EmeraldContainer.copy(alpha = 0.65f)
                    } else {
                        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = uiState.connectionStatusDetail,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (uiState.connectionTestSuccess == true) {
                            EmeraldSuccess
                        } else {
                            MaterialTheme.colorScheme.onErrorContainer
                        },
                        modifier = Modifier
                            .padding(10.dp)
                            .testTag("gemini_connection_detail_text")
                    )
                }
            }

            Text(
                text = stringResource(R.string.settings_gemini_key_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            OutlinedTextField(
                value = apiKeyDraft,
                onValueChange = { apiKeyDraft = it },
                label = { Text(stringResource(R.string.settings_gemini_key_label)) },
                placeholder = { Text(stringResource(R.string.settings_gemini_key_placeholder)) },
                singleLine = true,
                visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(
                        onClick = { showApiKey = !showApiKey },
                        modifier = Modifier.testTag("toggle_gemini_key_visibility")
                    ) {
                        Icon(
                            imageVector = if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = stringResource(R.string.settings_gemini_key_label)
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("gemini_api_key_input")
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { onSaveGeminiApiKey(apiKeyDraft) },
                    enabled = !uiState.isTestingConnection,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("save_gemini_api_key_button")
                ) {
                    Text(stringResource(R.string.settings_gemini_save_button))
                }
                FilledTonalButton(
                    onClick = { onTestConnection(apiKeyDraft) },
                    enabled = !uiState.isTestingConnection,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("test_gemini_connection_button")
                ) {
                    if (uiState.isTestingConnection) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    } else {
                        Icon(
                            imageVector = Icons.Default.NetworkCheck,
                            contentDescription = stringResource(R.string.settings_gemini_test_button),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(stringResource(R.string.settings_gemini_test_button))
                }
            }

            if (uiState.settings.geminiApiKey.isNotBlank()) {
                OutlinedButton(
                    onClick = {
                        apiKeyDraft = ""
                        onSaveGeminiApiKey("")
                    },
                    enabled = !uiState.isTestingConnection,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("clear_gemini_api_key_button")
                ) {
                    Text(stringResource(R.string.settings_gemini_clear_button))
                }
            }

            HorizontalDivider()

            OutlinedTextField(
                value = localNameDraft,
                onValueChange = { localNameDraft = it },
                label = { Text(stringResource(R.string.settings_local_name_label)) },
                placeholder = { Text(stringResource(R.string.settings_local_name_placeholder)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Person,
                        contentDescription = null
                    )
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("local_user_name_input")
            )

            FilledTonalButton(
                onClick = { onSaveLocalUserName(localNameDraft) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("save_local_name_button")
            ) {
                Text(stringResource(R.string.settings_local_name_save_button))
            }
        }
    }
}
