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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.ai.ByomHttpClient
import com.example.model.ConnectionTestState
import com.example.model.McpServerState
import com.example.model.ModelProviderConfig
import com.example.model.ProviderType
import com.example.ui.theme.MonoCodeStyle

@Composable
fun ModelsAndBridgeScreen(
    activeProviderType: ProviderType,
    providerConfigs: Map<ProviderType, ModelProviderConfig>,
    connectionTests: Map<ProviderType, ConnectionTestState>,
    mcpConfig: Triple<Int, Boolean, String>,
    mcpState: McpServerState,
    failoverNotice: String? = null,
    appCheckProviderLabel: String = "reCAPTCHA Enterprise",
    hasManualDebugToken: Boolean = false,
    onDismissFailoverNotice: () -> Unit = {},
    onRefreshBuiltinToken: () -> Unit = {},
    onSaveManualDebugToken: (String) -> Unit = {},
    onClearManualDebugToken: () -> Unit = {},
    onSelectProvider: (ProviderType) -> Unit,
    onSaveProfile: (ProviderType, String, String, Boolean, String?) -> Unit,
    onClearKey: (ProviderType) -> Unit,
    onTestConnection: (ProviderType) -> Unit,
    onToggleMcpServer: (Boolean) -> Unit,
    onUpdateMcpSettings: (Int, Boolean) -> Unit,
    onRegenerateMcpToken: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            Column(modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                Text(
                    text = "BRING YOUR OWN MODEL (BYOM)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Use built-in keyless Gemini (auto-failover enabled) or connect OpenAI, Claude, OpenRouter, or local Ollama",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (!failoverNotice.isNullOrBlank()) {
            item {
                Surface(
                    modifier = Modifier
                        .widthIn(max = 720.dp)
                        .fillMaxWidth()
                        .testTag("failover_notice_banner"),
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f))
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = "Auto-failover notice",
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = failoverNotice,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = onDismissFailoverNotice,
                            modifier = Modifier.testTag("dismiss_failover_notice_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Dismiss auto-failover notice",
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }
        }

        items(ProviderType.entries, key = { it.name }) { type ->
            val config = providerConfigs[type] ?: ModelProviderConfig(providerType = type)
            val testState = connectionTests[type] ?: ConnectionTestState.Idle
            val isActive = activeProviderType == type

            androidx.compose.foundation.layout.Box(modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                ProviderProfileCard(
                    type = type,
                    config = config,
                    isActive = isActive,
                    testState = testState,
                    appCheckProviderLabel = appCheckProviderLabel,
                    hasManualDebugToken = hasManualDebugToken,
                    onSelect = { onSelectProvider(type) },
                    onSwitchToBuiltinGemini = { onSelectProvider(ProviderType.BUILTIN_GEMINI) },
                    onRefreshBuiltinToken = onRefreshBuiltinToken,
                    onSaveManualDebugToken = onSaveManualDebugToken,
                    onClearManualDebugToken = onClearManualDebugToken,
                    onSave = { modelId, baseUrl, vision, apiKey ->
                        onSaveProfile(type, modelId, baseUrl, vision, apiKey)
                    },
                    onClearKey = { onClearKey(type) },
                    onTest = { onTestConnection(type) }
                )
            }
        }

        item {
            androidx.compose.foundation.layout.Box(modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                McpBridgeCard(
                    mcpConfig = mcpConfig,
                    mcpState = mcpState,
                    onToggle = onToggleMcpServer,
                    onUpdateSettings = onUpdateMcpSettings,
                    onRegenerateToken = onRegenerateMcpToken
                )
            }
        }
    }
}

@Composable
private fun ProviderProfileCard(
    type: ProviderType,
    config: ModelProviderConfig,
    isActive: Boolean,
    testState: ConnectionTestState,
    appCheckProviderLabel: String,
    hasManualDebugToken: Boolean,
    onSelect: () -> Unit,
    onSwitchToBuiltinGemini: () -> Unit,
    onRefreshBuiltinToken: () -> Unit,
    onSaveManualDebugToken: (String) -> Unit,
    onClearManualDebugToken: () -> Unit,
    onSave: (String, String, Boolean, String?) -> Unit,
    onClearKey: () -> Unit,
    onTest: () -> Unit
) {
    var expanded by remember(type) { mutableStateOf(type == ProviderType.BUILTIN_GEMINI || isActive) }
    var modelIdText by remember(config.modelId) { mutableStateOf(config.modelId) }
    var baseUrlText by remember(config.baseUrl) { mutableStateOf(config.baseUrl) }
    var visionEnabled by remember(config.visionEnabled) { mutableStateOf(config.visionEnabled) }
    var apiKeyInput by remember { mutableStateOf("") }
    var showKey by remember { mutableStateOf(false) }
    var debugTokenInput by remember { mutableStateOf("") }
    var showDebugTokenEditor by remember { mutableStateOf(false) }

    Surface(
        onClick = { expanded = !expanded },
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 2.dp,
        border = BorderStroke(
            1.dp,
            if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    RadioButton(
                        selected = isActive,
                        onClick = onSelect,
                        modifier = Modifier.testTag("select_provider_${type.name.lowercase()}")
                    )
                    Column {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = type.label,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (type == ProviderType.BUILTIN_GEMINI) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer
                                ) {
                                    Text(
                                        text = "KEYLESS • NO EXPIRY",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            } else if (config.hasStoredKey) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.secondaryContainer
                                ) {
                                    Text(
                                        text = "KEY SAVED",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = if (type == ProviderType.BUILTIN_GEMINI) {
                                "gemini-4-hydrogen + gemini-3.5-flash-lite failover"
                            } else {
                                config.modelId
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (type == ProviderType.BUILTIN_GEMINI) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Key,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (expanded) {
                if (type != ProviderType.BUILTIN_GEMINI) {
                    OutlinedTextField(
                        value = modelIdText,
                        onValueChange = { modelIdText = it },
                        label = { Text("Model ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (type.supportsLocalEndpoint || type == ProviderType.OPENAI || type == ProviderType.OPENROUTER) {
                        OutlinedTextField(
                            value = baseUrlText,
                            onValueChange = { baseUrlText = it },
                            label = { Text("Endpoint Base URL") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        label = {
                            Text(
                                if (config.hasStoredKey) "API Key (stored encrypted — enter to replace)"
                                else if (type.requiresApiKey) "API Key (encrypted via Android Keystore)"
                                else "Optional Bearer Token"
                            )
                        },
                        singleLine = true,
                        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showKey = !showKey }) {
                                Icon(
                                    imageVector = if (showKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showKey) "Hide key" else "Show key"
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Attach Screen Vision Frames",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Switch(checked = visionEnabled, onCheckedChange = { visionEnabled = it })
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                onSave(
                                    modelIdText,
                                    baseUrlText,
                                    visionEnabled,
                                    apiKeyInput.takeIf { it.isNotBlank() }
                                )
                                apiKeyInput = ""
                                onSelect()
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Text("Save & Use")
                        }
                        if (config.hasStoredKey) {
                            OutlinedButton(
                                onClick = onClearKey,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("Clear Key")
                            }
                        }
                    }
                } else {
                    Text(
                        text = "Built-in Gemini uses Firebase AI Logic ($appCheckProviderLabel) with no expiring user API key. External providers automatically fail over here if their key expires.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val hasAppCheckFailure = testState is ConnectionTestState.Failure &&
                        (testState.error.contains("app check", ignoreCase = true) ||
                            testState.error.contains("attestation", ignoreCase = true) ||
                            testState.error.contains("token", ignoreCase = true))
                    if (hasAppCheckFailure || hasManualDebugToken || showDebugTokenEditor) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = debugTokenInput,
                                onValueChange = { debugTokenInput = it },
                                label = { Text("Optional Firebase App Check Debug Token") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("builtin_debug_token_input")
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        if (debugTokenInput.isNotBlank()) {
                                            onSaveManualDebugToken(debugTokenInput)
                                            debugTokenInput = ""
                                            showDebugTokenEditor = false
                                        }
                                    },
                                    enabled = debugTokenInput.isNotBlank(),
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("save_builtin_debug_token_button")
                                ) {
                                    Text("Apply Debug Token")
                                }
                                if (hasManualDebugToken) {
                                    OutlinedButton(
                                        onClick = {
                                            onClearManualDebugToken()
                                            showDebugTokenEditor = false
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("clear_builtin_debug_token_button")
                                    ) {
                                        Text("Use reCAPTCHA")
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = onTest,
                        enabled = testState !is ConnectionTestState.Testing,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("test_provider_${type.name.lowercase()}")
                    ) {
                        if (testState is ConnectionTestState.Testing) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text("Test Connection")
                    }

                    if (type == ProviderType.BUILTIN_GEMINI) {
                        OutlinedButton(
                            onClick = onRefreshBuiltinToken,
                            enabled = testState !is ConnectionTestState.Testing,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("refresh_builtin_token_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("Refresh Token")
                        }
                    }

                    when (testState) {
                        is ConnectionTestState.Success -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "${testState.message} (${testState.latencyMs}ms)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        is ConnectionTestState.Failure -> {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = testState.error,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                                if (type != ProviderType.BUILTIN_GEMINI &&
                                    ByomHttpClient.isExpiredOrInvalidKeyResponse(null, testState.error)
                                ) {
                                    OutlinedButton(
                                        onClick = onSwitchToBuiltinGemini,
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("switch_to_keyless_gemini_${type.name.lowercase()}")
                                    ) {
                                        Text("Use Keyless Gemini")
                                    }
                                }
                            }
                        }
                        else -> Unit
                    }
                }
            }
        }
    }
}

@Composable
private fun McpBridgeCard(
    mcpConfig: Triple<Int, Boolean, String>,
    mcpState: McpServerState,
    onToggle: (Boolean) -> Unit,
    onUpdateSettings: (Int, Boolean) -> Unit,
    onRegenerateToken: () -> Unit
) {
    val (configuredPort, configuredLan, configuredToken) = mcpConfig
    var portInput by remember(configuredPort) { mutableStateOf(configuredPort.toString()) }
    var allowLan by remember(configuredLan) { mutableStateOf(configuredLan) }
    val clipboard = LocalClipboardManager.current

    val sampleCurl = remember(configuredPort, configuredLan, configuredToken) {
        val host = if (configuredLan) "<PHONE_IP>" else "127.0.0.1"
        "curl -X POST http://$host:$configuredPort/mcp -H \"Authorization: Bearer $configuredToken\" -d '{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\"}'"
    }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 2.dp,
        border = BorderStroke(
            1.dp,
            if (mcpState.isRunning) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline
        )
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Hub, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                    Column {
                        Text(
                            text = "MCP SERVER BRIDGE",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (mcpState.isRunning) {
                                "Listening on ${mcpState.bindHost}:${mcpState.port}"
                            } else {
                                "Let Claude Code, Codex, or Cursor drive Freefall safely"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(
                    checked = mcpState.isRunning,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("mcp_server_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = portInput,
                    onValueChange = { portInput = it.filter { ch -> ch.isDigit() }.take(5) },
                    label = { Text("Port") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Allow LAN", style = MaterialTheme.typography.labelSmall)
                    Switch(
                        checked = allowLan,
                        onCheckedChange = {
                            allowLan = it
                            onUpdateSettings(portInput.toIntOrNull() ?: 7842, it)
                        }
                    )
                }
                FilledTonalButton(
                    onClick = { onUpdateSettings(portInput.toIntOrNull() ?: 7842, allowLan) },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Apply")
                }
            }

            Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "BEARER TOKEN & RPC ENDPOINT",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Row {
                            IconButton(onClick = onRegenerateToken) {
                                Icon(
                                    Icons.Default.Refresh,
                                    contentDescription = "Regenerate MCP token",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            IconButton(onClick = { clipboard.setText(AnnotatedString(sampleCurl)) }) {
                                Icon(
                                    Icons.Default.ContentCopy,
                                    contentDescription = "Copy MCP curl snippet",
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                    Text(
                        text = sampleCurl,
                        style = MonoCodeStyle,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            if (mcpState.lastError != null) {
                Text(
                    text = mcpState.lastError,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
                )
            }
            if (mcpState.recentEvents.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    mcpState.recentEvents.take(4).forEach { ev ->
                        Text(
                            text = "• $ev",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
