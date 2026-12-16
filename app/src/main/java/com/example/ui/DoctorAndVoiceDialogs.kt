package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import com.example.agent.WhisperLoopbackClient
import com.example.model.DoctorFixTarget
import com.example.model.DoctorReport
import com.example.model.InstalledAppInfo
import com.example.model.VoiceSettingsConfig

@Composable
internal fun DoctorDiagnosticsDialog(
    report: DoctorReport?,
    isRunning: Boolean,
    onReRun: () -> Unit,
    onFixTarget: (DoctorFixTarget) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "JARVIS Doctor",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                FilledTonalButton(
                    onClick = onReRun,
                    enabled = !isRunning,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("doctor_rerun_button")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(" Check", modifier = Modifier.padding(start = 4.dp))
                }
            }
        },
        text = {
            if (isRunning && report == null) {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            } else if (report != null) {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 430.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    item {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = report.activeModelSummary,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = report.modelReachabilityNote,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = when (report.activeModelReachable) {
                                        true -> MaterialTheme.colorScheme.primary
                                        false -> MaterialTheme.colorScheme.error
                                        null -> MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }

                    items(report.checks) { item ->
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = if (item.passed) {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                            } else {
                                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)
                            },
                            border = BorderStroke(
                                1.dp,
                                if (item.passed) MaterialTheme.colorScheme.outline
                                else MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
                            )
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (item.passed) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                                        contentDescription = null,
                                        tint = if (item.passed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Column {
                                        Text(
                                            text = item.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = if (item.passed) item.detail else "${item.detail} • Fix: ${item.fixInstruction}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                if (!item.passed && item.fixTarget != null) {
                                    FilledTonalButton(
                                        onClick = { onFixTarget(item.fixTarget) },
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text("Fix")
                                    }
                                }
                            }
                        }
                    }

                    item {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "Visible API Keys (Names Only)",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                report.visibleApiKeyNames.forEach { line ->
                                    Text(
                                        text = line,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Close")
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun VoiceAndPrivacyDialog(
    voiceSettings: VoiceSettingsConfig,
    installedApps: List<InstalledAppInfo>,
    excludedCapturePackages: Set<String>,
    onSpeakRepliesChange: (Boolean) -> Unit,
    onUseOpenAiTtsChange: (Boolean) -> Unit,
    onLanguageChange: (String) -> Unit,
    onWhisperLocalChange: (Boolean) -> Unit,
    onWhisperUrlSave: (String) -> Unit,
    onToggleExcludedPackage: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var whisperUrlDraft by remember(voiceSettings.whisperLocalUrl) {
        mutableStateOf(voiceSettings.whisperLocalUrl)
    }
    var appFilter by remember { mutableStateOf("") }
    val urlIsValidLoopback = remember(whisperUrlDraft) {
        WhisperLoopbackClient.isLoopbackUrl(whisperUrlDraft)
    }
    val languages = remember {
        listOf(
            "en-US" to "English",
            "es-ES" to "Español",
            "fr-FR" to "Français",
            "de-DE" to "Deutsch",
            "pt-BR" to "Português",
            "ar-SA" to "العربية",
            "hi-IN" to "हिन्दी",
            "zh-CN" to "中文",
            "ja-JP" to "日本語",
            "ko-KR" to "한국어",
            "ru-RU" to "Русский"
        )
    }
    val filteredApps = remember(installedApps, appFilter) {
        val q = appFilter.trim().lowercase()
        if (q.isEmpty()) installedApps.take(40)
        else installedApps.filter {
            it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }.take(40)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = "Voice & Screen Privacy",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 430.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("Speak Replies", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Speaks answers in JARVIS male voice & drives floating HUD waveform",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = voiceSettings.speakReplies,
                            onCheckedChange = onSpeakRepliesChange,
                            modifier = Modifier.testTag("voice_speak_replies_switch")
                        )
                    }
                }

                if (voiceSettings.speakReplies) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text("OpenAI Voice (Optional)", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Uses OpenAI tts-1 when key is configured",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = voiceSettings.useOpenAiTts,
                                onCheckedChange = onUseOpenAiTtsChange
                            )
                        }
                    }
                }

                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Speech Language", style = MaterialTheme.typography.titleMedium)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            languages.forEach { (tag, name) ->
                                FilterChip(
                                    selected = voiceSettings.sttLanguage.equals(tag, ignoreCase = true),
                                    onClick = { onLanguageChange(tag) },
                                    label = { Text("$name ($tag)") },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }
                    }
                }

                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text("Voice Stays on Phone (Whisper)", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Strict 127.0.0.1 loopback only — redirects & proxies refused",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = voiceSettings.whisperLocalEnabled,
                                onCheckedChange = onWhisperLocalChange,
                                modifier = Modifier.testTag("whisper_local_switch")
                            )
                        }
                        if (voiceSettings.whisperLocalEnabled) {
                            OutlinedTextField(
                                value = whisperUrlDraft,
                                onValueChange = { whisperUrlDraft = it },
                                singleLine = true,
                                isError = !urlIsValidLoopback,
                                supportingText = {
                                    Text(
                                        if (urlIsValidLoopback) "Valid loopback endpoint"
                                        else "Must use http://127.0.0.1 or localhost"
                                    )
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = { onWhisperUrlSave(whisperUrlDraft) },
                                enabled = urlIsValidLoopback,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Save Loopback URL")
                            }
                        }
                    }
                }

                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            "Hide Apps from Screen Capture (${excludedCapturePackages.size})",
                            style = MaterialTheme.typography.titleMedium
                        )
                        OutlinedTextField(
                            value = appFilter,
                            onValueChange = { appFilter = it },
                            placeholder = { Text("Filter apps to exclude...") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                items(filteredApps, key = { it.packageName }) { app ->
                    val excluded = app.packageName in excludedCapturePackages
                    Surface(
                        onClick = { onToggleExcludedPackage(app.packageName) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = MaterialTheme.shapes.medium,
                        color = if (excluded) {
                            MaterialTheme.colorScheme.tertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = app.label,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (excluded) "Excluded" else "Allowed",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (excluded) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Done")
            }
        }
    )
}
