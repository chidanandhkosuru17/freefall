package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.model.AgentMode
import com.example.model.AgentStatus
import com.example.model.ModelProviderConfig
import com.example.model.SafetyGateRequest
import com.example.model.SafetyGateUserChoice

private enum class FreefallDestination(
    val route: String,
    val label: String,
    val icon: ImageVector
) {
    CONSOLE("console", "Console", Icons.Default.Terminal),
    INSPECTOR("inspector", "Inspector", Icons.Default.Tune),
    MODELS("models", "Models", Icons.Default.Hub),
    SAFETY("safety", "Safety", Icons.Default.Security)
}

@Composable
fun FreefallApp(
    viewModel: MainViewModel,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenAppInfoSettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onRequestScreenCapture: () -> Unit,
    onRequestMicPermission: () -> Unit,
    onRequestCallPermission: () -> Unit,
    onRequestSmsPermission: () -> Unit,
    onRequestContactsPermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRequestAllRuntimePermissions: () -> Unit,
    onToggleVoice: () -> Unit,
    onStartPushToTalk: () -> Unit,
    onReleasePushToTalk: () -> Unit,
    onToggleWakeWord: (Boolean) -> Unit
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: FreefallDestination.CONSOLE.route

    val commandInput by viewModel.commandInput.collectAsStateWithLifecycle()
    val agentStatus by viewModel.agentStatus.collectAsStateWithLifecycle()
    val voiceState by viewModel.voiceState.collectAsStateWithLifecycle()
    val agentMode by viewModel.agentMode.collectAsStateWithLifecycle()
    val voiceSettings by viewModel.voiceSettings.collectAsStateWithLifecycle()
    val doctorReport by viewModel.doctorReport.collectAsStateWithLifecycle()
    val doctorRunning by viewModel.doctorRunning.collectAsStateWithLifecycle()
    val wakeWordConfig by viewModel.wakeWordConfig.collectAsStateWithLifecycle()
    val wakeWordState by viewModel.wakeWordState.collectAsStateWithLifecycle()
    val readiness by viewModel.permissionReadiness.collectAsStateWithLifecycle()
    val safetyPolicy by viewModel.safetyPolicy.collectAsStateWithLifecycle()
    val activeProviderType by viewModel.activeProviderType.collectAsStateWithLifecycle()
    val providerConfigs by viewModel.providerConfigs.collectAsStateWithLifecycle()
    val installedApps by viewModel.installedApps.collectAsStateWithLifecycle()
    val targetAppPackage by viewModel.targetAppPackage.collectAsStateWithLifecycle()
    val overlayVisible by viewModel.overlayVisible.collectAsStateWithLifecycle()
    val backgroundServiceEnabled by viewModel.backgroundServiceEnabled.collectAsStateWithLifecycle()
    val sessions by viewModel.sessions.collectAsStateWithLifecycle()
    val recentSteps by viewModel.recentSteps.collectAsStateWithLifecycle()
    val connectionTests by viewModel.connectionTests.collectAsStateWithLifecycle()
    val mcpConfig by viewModel.mcpConfig.collectAsStateWithLifecycle()
    val mcpState by viewModel.mcpState.collectAsStateWithLifecycle()
    val hologramTheme by viewModel.hologramTheme.collectAsStateWithLifecycle()
    val diagnosticState by viewModel.diagnosticState.collectAsStateWithLifecycle()
    val failoverNotice by viewModel.failoverNotice.collectAsStateWithLifecycle()
    val appCheckProviderLabel by viewModel.appCheckProviderLabel.collectAsStateWithLifecycle()
    val hasManualDebugToken by viewModel.hasManualDebugToken.collectAsStateWithLifecycle()
    var showSettingsDialog by remember { mutableStateOf(false) }

    val activeConfig = providerConfigs[activeProviderType]
        ?: ModelProviderConfig(providerType = activeProviderType)

    val navigateTo: (FreefallDestination) -> Unit = { dest ->
        navController.navigate(dest.route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
    ) {
        val useRail = maxWidth >= 680.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                FreefallTopBar(
                    isActive = agentStatus.isActive,
                    agentMode = agentMode,
                    onStopClick = { viewModel.emergencyStop("Header Emergency Stop") },
                    onOpenSettings = {
                        viewModel.refreshSkydiveDiagnostics()
                        showSettingsDialog = true
                    }
                )
            },
            bottomBar = {
                if (!useRail) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface,
                        shadowElevation = 4.dp
                    ) {
                        Column {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            NavigationBar(
                                modifier = Modifier.navigationBarsPadding(),
                                containerColor = MaterialTheme.colorScheme.surface,
                                tonalElevation = 0.dp
                            ) {
                                FreefallDestination.entries.forEach { dest ->
                                    NavigationBarItem(
                                        selected = currentRoute == dest.route,
                                        onClick = { navigateTo(dest) },
                                        icon = { Icon(dest.icon, contentDescription = dest.label) },
                                        label = { Text(dest.label) },
                                        modifier = Modifier.testTag("nav_${dest.route}"),
                                        colors = NavigationBarItemDefaults.colors(
                                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                            selectedTextColor = MaterialTheme.colorScheme.primary,
                                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier.fillMaxSize().padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        modifier = Modifier.fillMaxHeight(),
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        FreefallDestination.entries.forEach { dest ->
                            NavigationRailItem(
                                selected = currentRoute == dest.route,
                                onClick = { navigateTo(dest) },
                                icon = { Icon(dest.icon, contentDescription = dest.label) },
                                label = { Text(dest.label) },
                                modifier = Modifier.testTag("rail_${dest.route}"),
                                colors = NavigationRailItemDefaults.colors(
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                    NavHost(
                        navController = navController,
                        startDestination = FreefallDestination.CONSOLE.route
                    ) {
                        composable(FreefallDestination.CONSOLE.route) {
                            ConsoleScreen(
                                commandInput = commandInput,
                                onCommandInputChange = viewModel::onCommandInputChange,
                                agentStatus = agentStatus,
                                voiceState = voiceState,
                                agentMode = agentMode,
                                voiceSettings = voiceSettings,
                                doctorReport = doctorReport,
                                doctorRunning = doctorRunning,
                                wakeWordConfig = wakeWordConfig,
                                wakeWordState = wakeWordState,
                                readiness = readiness,
                                safetyPolicy = safetyPolicy,
                                activeConfig = activeConfig,
                                installedApps = installedApps,
                                targetAppPackage = targetAppPackage,
                                overlayVisible = overlayVisible,
                                backgroundServiceEnabled = backgroundServiceEnabled,
                                failoverNotice = failoverNotice,
                                onDismissFailoverNotice = viewModel::dismissFailoverNotice,
                                onRunCommand = { viewModel.runCommand() },
                                onRunDemo = viewModel::runOfflineDemo,
                                onToggleVoice = onToggleVoice,
                                onStartPushToTalk = onStartPushToTalk,
                                onReleasePushToTalk = onReleasePushToTalk,
                                onEmergencyStop = { viewModel.emergencyStop("Console Emergency Stop") },
                                onSelectAgentMode = viewModel::setAgentMode,
                                onRunDoctor = { viewModel.runDoctorDiagnostics(testLiveModel = true) },
                                onNavigateToModels = { navigateTo(FreefallDestination.MODELS) },
                                onSpeakRepliesChange = viewModel::setSpeakReplies,
                                onUseOpenAiTtsChange = viewModel::setUseOpenAiTts,
                                onSttLanguageChange = viewModel::setSttLanguage,
                                onWhisperLocalChange = viewModel::setWhisperLocalEnabled,
                                onWhisperUrlSave = viewModel::setWhisperLocalUrl,
                                onToggleExcludedCapturePackage = viewModel::toggleExcludedCapturePackage,
                                onOpenAccessibilitySettings = onOpenAccessibilitySettings,
                                onOpenAppInfoSettings = onOpenAppInfoSettings,
                                onOpenOverlaySettings = onOpenOverlaySettings,
                                onRequestScreenCapture = onRequestScreenCapture,
                                onRequestMicPermission = onRequestMicPermission,
                                onRequestCallPermission = onRequestCallPermission,
                                onRequestSmsPermission = onRequestSmsPermission,
                                onRequestContactsPermission = onRequestContactsPermission,
                                onRequestNotificationPermission = onRequestNotificationPermission,
                                onRequestAllRuntimePermissions = onRequestAllRuntimePermissions,
                                onSelectTargetApp = viewModel::setTargetAppPackage,
                                onToggleOverlay = viewModel::setOverlayEnabled,
                                onToggleBackgroundService = viewModel::setBackgroundServiceEnabled,
                                onToggleDryRun = viewModel::setDryRun,
                                onToggleWakeWord = onToggleWakeWord,
                                onSaveWakePhrase = viewModel::setWakePhrase,
                                onToggleWakeChime = viewModel::setWakeChimeEnabled
                            )
                        }
                        composable(FreefallDestination.INSPECTOR.route) {
                            InspectorScreen(
                                sessions = sessions,
                                steps = recentSteps,
                                onPurgeLogs = viewModel::purgeAuditLogs
                            )
                        }
                        composable(FreefallDestination.MODELS.route) {
                            ModelsAndBridgeScreen(
                                activeProviderType = activeProviderType,
                                providerConfigs = providerConfigs,
                                connectionTests = connectionTests,
                                mcpConfig = mcpConfig,
                                mcpState = mcpState,
                                failoverNotice = failoverNotice,
                                appCheckProviderLabel = appCheckProviderLabel,
                                hasManualDebugToken = hasManualDebugToken,
                                onDismissFailoverNotice = viewModel::dismissFailoverNotice,
                                onRefreshBuiltinToken = viewModel::refreshBuiltinGeminiToken,
                                onSaveManualDebugToken = viewModel::saveManualDebugToken,
                                onClearManualDebugToken = viewModel::clearManualDebugToken,
                                onSelectProvider = viewModel::setActiveProvider,
                                onSaveProfile = viewModel::saveProviderProfile,
                                onClearKey = viewModel::clearProviderKey,
                                onTestConnection = viewModel::testProviderConnection,
                                onToggleMcpServer = viewModel::toggleMcpServer,
                                onUpdateMcpSettings = viewModel::updateMcpSettings,
                                onRegenerateMcpToken = viewModel::regenerateMcpToken
                            )
                        }
                        composable(FreefallDestination.SAFETY.route) {
                            SafetyScreen(
                                policy = safetyPolicy,
                                wakeWordConfig = wakeWordConfig,
                                wakeWordState = wakeWordState,
                                installedApps = installedApps,
                                onDryRunChange = viewModel::setDryRun,
                                onWakeWordToggle = onToggleWakeWord,
                                onWakeChimeChange = viewModel::setWakeChimeEnabled,
                                onConfirmSendChange = viewModel::setConfirmSend,
                                onConfirmDeleteChange = viewModel::setConfirmDelete,
                                onConfirmPurchaseChange = viewModel::setConfirmPurchase,
                                onConfirmSettingsChange = viewModel::setConfirmSettings,
                                onObserveUiTreeChange = viewModel::setObserveUiTree,
                                onVolumePanicChange = viewModel::setVolumePanic,
                                onScopedModeChange = viewModel::setScopedMode,
                                onToggleAllowedPackage = viewModel::toggleAllowedPackage,
                                onTestPanicStop = { viewModel.emergencyStop("Manual Panic Stop Test") }
                            )
                        }
                    }
                }
            }
        }
    }

    if (agentStatus is AgentStatus.AwaitingSafety) {
        SafetyGateDialog(
            request = (agentStatus as AgentStatus.AwaitingSafety).request,
            onChoice = viewModel::resolveSafetyGate
        )
    }

    if (showSettingsDialog) {
        SettingsAndDiagnosticsDialog(
            currentTheme = hologramTheme,
            diagnosticState = diagnosticState,
            onSelectTheme = viewModel::setHologramTheme,
            onSimulateMode = viewModel::simulateSkydiveMode,
            onVerifyAllModes = viewModel::verifyAllSkydiveModes,
            onStopSimulation = viewModel::stopDiagnosticSimulation,
            onDismiss = { showSettingsDialog = false }
        )
    }
}

@Composable
private fun FreefallTopBar(
    isActive: Boolean,
    agentMode: AgentMode,
    onStopClick: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val isCautionMode = agentMode == AgentMode.DRY_RUN || agentMode == AgentMode.GUIDE
    Surface(
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 1.dp
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.freefall_icon_fg_1797427874622),
                        contentDescription = "JARVIS logo",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .border(
                                1.5.dp,
                                if (isActive) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                                CircleShape
                            )
                    )
                    Text(
                        text = "JARVIS",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (isActive) {
                        Button(
                            onClick = onStopClick,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("topbar_stop_button"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Text("STOP", fontWeight = FontWeight.Bold)
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (isCautionMode) {
                                MaterialTheme.colorScheme.tertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.primaryContainer
                            },
                            border = BorderStroke(
                                1.dp,
                                if (isCautionMode) {
                                    MaterialTheme.colorScheme.tertiary.copy(alpha = 0.45f)
                                } else {
                                    MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                                }
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .background(
                                            if (isCautionMode) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary,
                                            CircleShape
                                        )
                                )
                                Text(
                                    text = agentMode.shortTag,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isCautionMode) {
                                        MaterialTheme.colorScheme.onTertiaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    }
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("open_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Open JARVIS Settings and Skydive Diagnostics",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun SafetyGateDialog(
    request: SafetyGateRequest,
    onChoice: (SafetyGateUserChoice) -> Unit
) {
    AlertDialog(
        onDismissRequest = { onChoice(SafetyGateUserChoice.DENY_HALT) },
        containerColor = MaterialTheme.colorScheme.surface,
        icon = {
            Icon(
                imageVector = Icons.Default.Warning,
                contentDescription = "Safety Gate warning",
                tint = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(32.dp)
            )
        },
        title = {
            Text(
                text = "Safety Gate: ${request.decision.category.label}",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "${request.action.action.name}: ${request.action.targetLabel ?: "UI Element"}",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = request.decision.reason,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Package: ${request.targetPackage.ifBlank { "unknown" }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onChoice(SafetyGateUserChoice.APPROVE_ONCE) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("safety_approve_button")
            ) {
                Text("Approve Once")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = { onChoice(SafetyGateUserChoice.SWITCH_DRY_RUN) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("safety_dry_run_button")
                ) {
                    Text("Dry-Run", color = MaterialTheme.colorScheme.tertiary)
                }
                OutlinedButton(
                    onClick = { onChoice(SafetyGateUserChoice.DENY_HALT) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("safety_deny_button"),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)
                ) {
                    Text("Deny & Halt", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    )
}
