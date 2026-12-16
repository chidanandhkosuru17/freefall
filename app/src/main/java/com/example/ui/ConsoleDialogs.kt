package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.InstalledAppInfo
import com.example.model.PermissionReadiness

@Composable
internal fun AppPickerDialog(
    installedApps: List<InstalledAppInfo>,
    selectedPackage: String?,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(installedApps, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) installedApps
        else installedApps.filter {
            it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Text(
                text = "Choose Target App (${installedApps.size})",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("Search installed apps...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("target_app_search_input"),
                    shape = MaterialTheme.shapes.medium,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outline
                    )
                )

                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    item {
                        Surface(
                            onClick = { onSelect(null) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = MaterialTheme.shapes.medium,
                            color = if (selectedPackage == null) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            }
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                Text(
                                    text = "All Apps (Full Phone Control)",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                    items(filtered, key = { it.packageName }) { app ->
                        val selected = app.packageName == selectedPackage
                        Surface(
                            onClick = { onSelect(app.packageName) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            shape = MaterialTheme.shapes.medium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                            }
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                                Text(
                                    text = app.label,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = app.packageName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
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

@Composable
internal fun AllPermissionsSetupDialog(
    readiness: PermissionReadiness,
    onDismiss: () -> Unit,
    onGrantAllRuntime: () -> Unit,
    onAccessibility: () -> Unit,
    onAppInfo: () -> Unit,
    onOverlay: () -> Unit,
    onScreenCapture: () -> Unit,
    onSms: () -> Unit,
    onContacts: () -> Unit,
    onCall: () -> Unit,
    onMic: () -> Unit,
    onNotifications: () -> Unit
) {
    val a11yDesc = when {
        readiness.accessibilityEnabled -> "Connected — tap, scroll & multi-window control active"
        readiness.accessibilityEnabledInSettings -> "Switch is ON in Settings — Android is binding (toggle Off & On if stuck)"
        else -> "Required to tap, scroll & control every app"
    }
    val hooks = listOf(
        Triple("Accessibility Touch Agent", a11yDesc, readiness.accessibilityEnabled to onAccessibility),
        Triple("Display Over Other Apps", "Keeps the compact Freefall logo floating everywhere", readiness.overlayEnabled to onOverlay),
        Triple("Screen Vision Capture", "Lets AI inspect any third-party app screen", readiness.screenCaptureReady to onScreenCapture),
        Triple("Send SMS Directly", "Dispatches text messages in background", readiness.smsPermissionGranted to onSms),
        Triple("Read Contacts", "Resolves saved phone numbers & emails", readiness.contactsGranted to onContacts),
        Triple("Direct Phone Calls", "Places phone calls to saved contacts", readiness.callPhoneGranted to onCall),
        Triple("Microphone", "Voice commands & always-on wake word", readiness.micPermissionGranted to onMic),
        Triple("Background Notifications", "Keeps background listener & floating logo active", readiness.notificationPermissionGranted to onNotifications)
    )
    val readyCount = hooks.count { it.third.first }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Full-Phone Setup ($readyCount / 8)",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                LinearProgressIndicator(
                    progress = { readyCount / 8f },
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }
        },
        text = {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onGrantAllRuntime,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("grant_all_runtime_button"),
                            shape = MaterialTheme.shapes.medium
                        ) {
                            Text("Grant All Runtime Permissions")
                        }
                        if (!readiness.accessibilityEnabled) {
                            OutlinedButton(
                                onClick = onAppInfo,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("wizard_app_info_button"),
                                shape = MaterialTheme.shapes.medium
                            ) {
                                Text("Unblock Restricted (App Info)")
                            }
                        }
                    }
                }
                items(hooks) { (title, desc, statusAndAction) ->
                    val (ready, action) = statusAndAction
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = if (ready) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (ready) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                            else MaterialTheme.colorScheme.outline
                        )
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = desc,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (ready) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "$title enabled",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(24.dp)
                                )
                            } else {
                                FilledTonalButton(
                                    onClick = action,
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Text("Enable")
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
                modifier = Modifier.heightIn(min = 48.dp).testTag("close_setup_wizard_button")
            ) {
                Text("Done")
            }
        }
    )
}
