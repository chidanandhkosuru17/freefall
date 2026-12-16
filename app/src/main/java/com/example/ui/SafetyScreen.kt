package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.InstalledAppInfo
import com.example.model.SafetyPolicyConfig
import com.example.model.WakeWordConfig
import com.example.model.WakeWordState

@Composable
fun SafetyScreen(
    policy: SafetyPolicyConfig,
    wakeWordConfig: WakeWordConfig,
    wakeWordState: WakeWordState,
    installedApps: List<InstalledAppInfo>,
    onDryRunChange: (Boolean) -> Unit,
    onWakeWordToggle: (Boolean) -> Unit,
    onWakeChimeChange: (Boolean) -> Unit,
    onConfirmSendChange: (Boolean) -> Unit,
    onConfirmDeleteChange: (Boolean) -> Unit,
    onConfirmPurchaseChange: (Boolean) -> Unit,
    onConfirmSettingsChange: (Boolean) -> Unit,
    onObserveUiTreeChange: (Boolean) -> Unit,
    onVolumePanicChange: (Boolean) -> Unit,
    onScopedModeChange: (Boolean) -> Unit,
    onToggleAllowedPackage: (String) -> Unit,
    onTestPanicStop: () -> Unit
) {
    var appSearchQuery by remember { mutableStateOf("") }
    val filteredApps = remember(installedApps, appSearchQuery) {
        val q = appSearchQuery.trim().lowercase()
        if (q.isEmpty()) installedApps
        else installedApps.filter {
            it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Column(
                modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Dry-Run Sandbox Card
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 2.dp,
                    border = BorderStroke(
                        1.dp,
                        if (policy.dryRunEnabled) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outline
                    )
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f).padding(end = 12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Science,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary
                            )
                            Column {
                                Text(
                                    text = "Dry-Run Sandbox Mode",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Plans real steps and renders target reticles without dispatching real clicks or typing.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Switch(
                            checked = policy.dryRunEnabled,
                            onCheckedChange = onDryRunChange,
                            modifier = Modifier.testTag("safety_dry_run_switch")
                        )
                    }
                }

                // Always-On Wake Word Safety & Background Listener Card
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 2.dp,
                    border = BorderStroke(
                        1.dp,
                        if (wakeWordConfig.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                    )
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.RecordVoiceOver,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "ALWAYS-ON WAKE WORD (${wakeWordConfig.wakePhrase.uppercase()})",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        val statusText = when (wakeWordState) {
                            is WakeWordState.Armed -> "Background mic armed for '${wakeWordState.phrase}'"
                            WakeWordState.PausedForAgent -> "Paused while active agent command runs"
                            is WakeWordState.Triggered -> "Wake detected"
                            is WakeWordState.Error -> wakeWordState.message
                            WakeWordState.Disabled -> "Background wake listener is off"
                        }
                        SafetyToggleRow(
                            title = "Background Wake-Word Activation",
                            subtitle = statusText,
                            checked = wakeWordConfig.enabled,
                            testTag = "safety_wake_word_switch",
                            onCheckedChange = onWakeWordToggle
                        )
                        SafetyToggleRow(
                            title = "Wake Confirmation Chime",
                            subtitle = "Play tone before listening for follow-up commands",
                            checked = wakeWordConfig.chimeEnabled,
                            testTag = "safety_wake_chime_switch",
                            onCheckedChange = onWakeChimeChange
                        )
                    }
                }

                // Code-Enforced Safety Gate Rules
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 2.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Security,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "CODE-ENFORCED SAFETY GATE",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(
                            text = "Deterministic local rules pause execution for explicit confirmation regardless of AI confidence.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        SafetyToggleRow(
                            title = "Confirm before Sending / Posting",
                            subtitle = "Messages, emails, replies, form submissions",
                            checked = policy.requireConfirmSend,
                            testTag = "gate_send_switch",
                            onCheckedChange = onConfirmSendChange
                        )
                        SafetyToggleRow(
                            title = "Confirm before Deleting / Erasing",
                            subtitle = "Delete, trash, uninstall, clear all",
                            checked = policy.requireConfirmDelete,
                            testTag = "gate_delete_switch",
                            onCheckedChange = onConfirmDeleteChange
                        )
                        SafetyToggleRow(
                            title = "Confirm before Paying / Purchasing",
                            subtitle = "Checkout, place order, wallet transfers",
                            checked = policy.requireConfirmPurchase,
                            testTag = "gate_purchase_switch",
                            onCheckedChange = onConfirmPurchaseChange
                        )
                        SafetyToggleRow(
                            title = "Confirm System & Security Settings",
                            subtitle = "Android Settings, permissions, security panels",
                            checked = policy.requireConfirmSettings,
                            testTag = "gate_settings_switch",
                            onCheckedChange = onConfirmSettingsChange
                        )
                        SafetyToggleRow(
                            title = "Attach Accessibility UI Tree",
                            subtitle = "Send compact interactive bounds alongside screenshot",
                            checked = policy.observeUiTree,
                            testTag = "gate_ui_tree_switch",
                            onCheckedChange = onObserveUiTreeChange
                        )
                    }
                }

                // Emergency Stop Card
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 2.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f))
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        SafetyToggleRow(
                            title = "Double Volume-Down Panic Stop",
                            subtitle = "Press Volume Down twice within 1 second to halt immediately",
                            checked = policy.volumePanicEnabled,
                            testTag = "volume_panic_switch",
                            onCheckedChange = onVolumePanicChange
                        )
                        OutlinedButton(
                            onClick = onTestPanicStop,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("test_panic_stop_button"),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)
                        ) {
                            Icon(
                                Icons.Default.StopCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Trigger Panic Stop Now", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }

                // Scoped App Allowlist Header
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 2.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                text = "SCOPED APP PRIVACY ALLOWLIST",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }
                        SafetyToggleRow(
                            title = "Restrict Agent to Allowed Apps Only",
                            subtitle = "Blocks gestures outside checked apps below (${installedApps.size} installed)",
                            checked = policy.scopedModeEnabled,
                            testTag = "scoped_mode_switch",
                            onCheckedChange = onScopedModeChange
                        )
                        if (policy.scopedModeEnabled) {
                            OutlinedTextField(
                                value = appSearchQuery,
                                onValueChange = { appSearchQuery = it },
                                placeholder = { Text("Search all installed apps...") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("safety_app_search_input"),
                                shape = MaterialTheme.shapes.medium,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = MaterialTheme.colorScheme.secondary,
                                    unfocusedBorderColor = MaterialTheme.colorScheme.outline
                                )
                            )
                        }
                    }
                }
            }
        }

        if (policy.scopedModeEnabled) {
            items(filteredApps, key = { it.packageName }) { app ->
                val checked = app.packageName in policy.allowedPackages
                Surface(
                    onClick = { onToggleAllowedPackage(app.packageName) },
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().heightIn(min = 48.dp),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { onToggleAllowedPackage(app.packageName) }
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = app.label,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = app.packageName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SafetyToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
