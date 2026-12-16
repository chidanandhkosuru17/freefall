package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.MedicalServices
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PriorityHigh
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.agent.VoiceState
import com.example.model.AgentMode
import com.example.model.AgentStatus
import com.example.model.DoctorFixTarget
import com.example.model.DoctorReport
import com.example.model.HudStage
import com.example.model.InstalledAppInfo
import com.example.model.ModelProviderConfig
import com.example.model.PermissionReadiness
import com.example.model.SafetyPolicyConfig
import com.example.model.VoiceSettingsConfig
import com.example.model.WakeWordConfig
import com.example.model.WakeWordState
import com.example.ui.theme.AmberCaution
import com.example.ui.theme.CrimsonSignal
import com.example.ui.theme.LocalHologramPalette
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun ConsoleScreen(
    commandInput: String,
    onCommandInputChange: (String) -> Unit,
    agentStatus: AgentStatus,
    voiceState: VoiceState,
    agentMode: AgentMode,
    voiceSettings: VoiceSettingsConfig,
    doctorReport: DoctorReport?,
    doctorRunning: Boolean,
    wakeWordConfig: WakeWordConfig,
    wakeWordState: WakeWordState,
    readiness: PermissionReadiness,
    safetyPolicy: SafetyPolicyConfig,
    activeConfig: ModelProviderConfig,
    installedApps: List<InstalledAppInfo>,
    targetAppPackage: String?,
    overlayVisible: Boolean,
    backgroundServiceEnabled: Boolean,
    failoverNotice: String? = null,
    onDismissFailoverNotice: () -> Unit = {},
    onRunCommand: () -> Unit,
    onRunDemo: () -> Unit,
    onToggleVoice: () -> Unit,
    onStartPushToTalk: () -> Unit,
    onReleasePushToTalk: () -> Unit,
    onEmergencyStop: () -> Unit,
    onSelectAgentMode: (AgentMode) -> Unit,
    onRunDoctor: () -> Unit,
    onNavigateToModels: () -> Unit,
    onSpeakRepliesChange: (Boolean) -> Unit,
    onUseOpenAiTtsChange: (Boolean) -> Unit,
    onSttLanguageChange: (String) -> Unit,
    onWhisperLocalChange: (Boolean) -> Unit,
    onWhisperUrlSave: (String) -> Unit,
    onToggleExcludedCapturePackage: (String) -> Unit,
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
    onSelectTargetApp: (String?) -> Unit,
    onToggleOverlay: (Boolean) -> Unit,
    onToggleBackgroundService: (Boolean) -> Unit,
    onToggleDryRun: (Boolean) -> Unit,
    onToggleWakeWord: (Boolean) -> Unit,
    onSaveWakePhrase: (String) -> Unit,
    onToggleWakeChime: (Boolean) -> Unit
) {
    var showSetupWizard by remember { mutableStateOf(false) }
    var showAppPicker by remember { mutableStateOf(false) }
    var showVoicePrivacy by remember { mutableStateOf(false) }
    var showDoctorDialog by remember { mutableStateOf(false) }

    val readyCount = listOf(
        readiness.accessibilityEnabled,
        readiness.smsPermissionGranted,
        readiness.callPhoneGranted,
        readiness.contactsGranted,
        readiness.screenCaptureReady,
        readiness.overlayEnabled,
        readiness.micPermissionGranted,
        readiness.notificationPermissionGranted
    ).count { it }

    val isListening = voiceState is VoiceState.Listening || agentStatus is AgentStatus.Listening
    val isRunning = agentStatus.isActive
    val effectiveStage = when {
        voiceState is VoiceState.Listening -> HudStage.LISTENING
        voiceState is VoiceState.Error && agentStatus is AgentStatus.Idle -> HudStage.ERROR
        else -> agentStatus.toHudStage()
    }

    val pillText = when {
        voiceState is VoiceState.Listening -> "Listening"
        voiceState is VoiceState.Error && agentStatus is AgentStatus.Idle -> voiceState.message.take(26)
        agentStatus is AgentStatus.Observing || agentStatus is AgentStatus.Thinking -> "Thinking"
        agentStatus is AgentStatus.DryRunPreview -> if (agentStatus.reticle?.isGuide == true) "Guiding" else "Working"
        agentStatus is AgentStatus.Acting -> "Working"
        agentStatus is AgentStatus.AwaitingSafety || agentStatus is AgentStatus.Halted -> "Paused"
        agentStatus is AgentStatus.Error -> agentStatus.message.take(26)
        agentStatus is AgentStatus.Completed -> "Done"
        else -> ""
    }

    val liveTranscriptOrReply = when {
        voiceState is VoiceState.Listening && voiceState.partialText.isNotBlank() -> voiceState.partialText
        voiceState is VoiceState.Error && agentStatus is AgentStatus.Idle -> voiceState.message
        agentStatus is AgentStatus.Listening && agentStatus.partialTranscript.isNotBlank() -> agentStatus.partialTranscript
        agentStatus is AgentStatus.Observing -> "Observing: ${agentStatus.goal}"
        agentStatus is AgentStatus.Thinking -> "Thinking via ${agentStatus.providerLabel}..."
        agentStatus is AgentStatus.Acting -> agentStatus.summary
        agentStatus is AgentStatus.DryRunPreview -> agentStatus.reticle?.guideNote ?: agentStatus.summary
        agentStatus is AgentStatus.Completed -> agentStatus.summary
        agentStatus is AgentStatus.Halted -> agentStatus.reason
        agentStatus is AgentStatus.Error -> agentStatus.message
        else -> ""
    }
    val isStatusError = effectiveStage == HudStage.ERROR

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f),
                        MaterialTheme.colorScheme.background,
                        MaterialTheme.colorScheme.background
                    )
                )
            )
            .imePadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Top minimal icon dock
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    HoloIconChip(
                        icon = Icons.Default.Tune,
                        contentDescription = "Setup permissions ($readyCount of 8 ready)",
                        active = readyCount == 8,
                        warning = !readiness.accessibilityEnabled,
                        testTag = "open_setup_wizard_button",
                        onClick = { showSetupWizard = true }
                    )
                    HoloIconChip(
                        icon = Icons.Default.RecordVoiceOver,
                        contentDescription = "Toggle JARVIS wake word",
                        active = wakeWordConfig.enabled,
                        testTag = "wake_word_switch",
                        onClick = { onToggleWakeWord(!wakeWordConfig.enabled) }
                    )
                    HoloIconChip(
                        icon = Icons.Default.Layers,
                        contentDescription = "Toggle floating logo HUD",
                        active = overlayVisible && readiness.overlayEnabled,
                        testTag = "overlay_hud_switch",
                        onClick = {
                            if (readiness.overlayEnabled) {
                                onToggleOverlay(!overlayVisible)
                            } else {
                                onOpenOverlaySettings()
                            }
                        }
                    )
                    HoloIconChip(
                        icon = Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = "Voice, language & capture privacy",
                        active = voiceSettings.speakReplies || voiceSettings.whisperLocalEnabled,
                        testTag = "voice_privacy_button",
                        onClick = { showVoicePrivacy = true }
                    )
                    HoloIconChip(
                        icon = Icons.Default.Apps,
                        contentDescription = "Pick target app",
                        active = targetAppPackage != null,
                        testTag = "target_app_picker_button",
                        onClick = { showAppPicker = true }
                    )
                    HoloIconChip(
                        icon = Icons.Default.MedicalServices,
                        contentDescription = "Run JARVIS Doctor check",
                        active = doctorReport?.checks?.all { it.passed } == true,
                        testTag = "open_doctor_button",
                        onClick = {
                            showDoctorDialog = true
                            onRunDoctor()
                        }
                    )
                }

                // Compact 4-mode Skydive selector: Drive | Dry | BG | Guide
                ModePillBar(
                    selectedMode = agentMode,
                    onSelectMode = onSelectAgentMode
                )

                if (!failoverNotice.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
                        modifier = Modifier.testTag("console_failover_notice")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp)
                        ) {
                            Text(
                                text = failoverNotice,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            IconButton(
                                onClick = onDismissFailoverNotice
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Dismiss failover notice",
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Centerpiece: 7-Stage Blue Glowing JARVIS Hologram Orb + Skydive Pill
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                HologramAgentOrb(
                    stage = effectiveStage,
                    isDryRun = agentMode == AgentMode.DRY_RUN || agentMode == AgentMode.GUIDE,
                    rmsDb = (voiceState as? VoiceState.Listening)?.rmsDb ?: 0f,
                    onTap = {
                        if (isRunning && !isListening) onEmergencyStop() else onToggleVoice()
                    },
                    onPushToTalkStart = onStartPushToTalk,
                    onPushToTalkRelease = onReleasePushToTalk
                )

                AnimatedVisibility(visible = effectiveStage != HudStage.IDLE && pillText.isNotEmpty()) {
                    HologramStagePill(
                        stage = effectiveStage,
                        label = pillText,
                        onStopClick = onEmergencyStop,
                        modifier = Modifier.padding(top = 10.dp)
                    )
                }

                if (liveTranscriptOrReply.isNotBlank()) {
                    Text(
                        text = liveTranscriptOrReply,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isStatusError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(top = 8.dp, start = 24.dp, end = 24.dp)
                            .testTag("hologram_status_label")
                    )
                }
            }

            // Typing Box with Mic & Send Button
            CommandTypingBar(
                value = commandInput,
                onValueChange = onCommandInputChange,
                isListening = isListening,
                isRunning = isRunning,
                onToggleVoice = onToggleVoice,
                onSend = onRunCommand,
                onStop = onEmergencyStop
            )
        }
    }

    if (showSetupWizard) {
        AllPermissionsSetupDialog(
            readiness = readiness,
            onDismiss = { showSetupWizard = false },
            onGrantAllRuntime = onRequestAllRuntimePermissions,
            onAccessibility = onOpenAccessibilitySettings,
            onAppInfo = onOpenAppInfoSettings,
            onOverlay = onOpenOverlaySettings,
            onScreenCapture = onRequestScreenCapture,
            onSms = onRequestSmsPermission,
            onContacts = onRequestContactsPermission,
            onCall = onRequestCallPermission,
            onMic = onRequestMicPermission,
            onNotifications = onRequestNotificationPermission
        )
    }

    if (showAppPicker) {
        AppPickerDialog(
            installedApps = installedApps,
            selectedPackage = targetAppPackage,
            onSelect = { pkg ->
                onSelectTargetApp(pkg)
                showAppPicker = false
            },
            onDismiss = { showAppPicker = false }
        )
    }

    if (showVoicePrivacy) {
        VoiceAndPrivacyDialog(
            voiceSettings = voiceSettings,
            installedApps = installedApps,
            excludedCapturePackages = safetyPolicy.excludedCapturePackages,
            onSpeakRepliesChange = onSpeakRepliesChange,
            onUseOpenAiTtsChange = onUseOpenAiTtsChange,
            onLanguageChange = onSttLanguageChange,
            onWhisperLocalChange = onWhisperLocalChange,
            onWhisperUrlSave = onWhisperUrlSave,
            onToggleExcludedPackage = onToggleExcludedCapturePackage,
            onDismiss = { showVoicePrivacy = false }
        )
    }

    if (showDoctorDialog) {
        DoctorDiagnosticsDialog(
            report = doctorReport,
            isRunning = doctorRunning,
            onReRun = onRunDoctor,
            onFixTarget = { target ->
                showDoctorDialog = false
                when (target) {
                    DoctorFixTarget.ACCESSIBILITY -> onOpenAccessibilitySettings()
                    DoctorFixTarget.OVERLAY -> onOpenOverlaySettings()
                    DoctorFixTarget.SCREEN_CAPTURE -> onRequestScreenCapture()
                    DoctorFixTarget.MIC -> onRequestMicPermission()
                    DoctorFixTarget.SMS -> onRequestSmsPermission()
                    DoctorFixTarget.CONTACTS -> onRequestContactsPermission()
                    DoctorFixTarget.CALL_PHONE -> onRequestCallPermission()
                    DoctorFixTarget.NOTIFICATIONS -> onRequestNotificationPermission()
                    DoctorFixTarget.MODELS -> onNavigateToModels()
                    DoctorFixTarget.VOICE -> showVoicePrivacy = true
                }
            },
            onDismiss = { showDoctorDialog = false }
        )
    }
}

@Composable
private fun ModePillBar(
    selectedMode: AgentMode,
    onSelectMode: (AgentMode) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        shadowElevation = 2.dp,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier.padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            AgentMode.entries.forEach { mode ->
                val selected = mode == selectedMode
                Surface(
                    onClick = { onSelectMode(mode) },
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("mode_pill_${mode.name.lowercase()}"),
                    shape = RoundedCornerShape(999.dp),
                    color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = mode.label,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HologramStagePill(
    stage: HudStage,
    label: String,
    onStopClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalHologramPalette.current
    val dotColor = when (stage) {
        HudStage.IDLE -> palette.primaryGlow
        HudStage.LISTENING -> palette.accentGlow
        HudStage.THINKING -> palette.primaryGlow
        HudStage.WORKING -> palette.secondaryDeep
        HudStage.PAUSED -> AmberCaution
        HudStage.ERROR -> CrimsonSignal
        HudStage.DONE -> Color(0xFF10B981)
    }
    Surface(
        onClick = onStopClick,
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag("hologram_stage_pill"),
        shape = RoundedCornerShape(999.dp),
        color = palette.hudPillDark,
        shadowElevation = 6.dp,
        border = BorderStroke(1.dp, dotColor.copy(alpha = 0.55f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(dotColor, CircleShape)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 220.dp)
            )
            Surface(
                shape = CircleShape,
                color = Color.White.copy(alpha = 0.16f),
                modifier = Modifier.size(20.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(Color.White, RoundedCornerShape(1.5.dp))
                    )
                }
            }
        }
    }
}

@Composable
private fun HologramAgentOrb(
    stage: HudStage,
    isDryRun: Boolean,
    rmsDb: Float,
    onTap: () -> Unit,
    onPushToTalkStart: () -> Unit,
    onPushToTalkRelease: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    val isListening = stage == HudStage.LISTENING
    val isThinking = stage == HudStage.THINKING
    val isWorking = stage == HudStage.WORKING

    val infinite = rememberInfiniteTransition(label = "holoOrb")
    val spinOuter by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (isListening || isWorking) 3900 else 10500,
                easing = LinearEasing
            )
        ),
        label = "spinOuter"
    )
    val spinInner by infinite.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (isListening || isWorking) 3000 else 8200,
                easing = LinearEasing
            )
        ),
        label = "spinInner"
    )
    val wavePhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (isListening) 1350 else 2800,
                easing = LinearEasing
            )
        ),
        label = "wavePhase"
    )
    val stageCycle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1550, easing = LinearEasing)
        ),
        label = "stageCycle"
    )
    val pulse by infinite.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (isListening || isWorking) 660 else 1850,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )
    val voiceLevel by animateFloatAsState(
        targetValue = if (isListening) (rmsDb / 10f).coerceIn(0f, 1f) else 0f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 260f),
        label = "voiceLevel"
    )
    val listeningBlend by animateFloatAsState(
        targetValue = if (isListening) 1f else if (isWorking || isThinking) 0.45f else 0f,
        animationSpec = tween(durationMillis = 260),
        label = "listeningBlend"
    )

    val palette = LocalHologramPalette.current
    val coreBlue = when (stage) {
        HudStage.ERROR -> CrimsonSignal
        HudStage.PAUSED -> AmberCaution
        HudStage.WORKING -> if (isDryRun) AmberCaution else palette.secondaryDeep
        HudStage.LISTENING -> palette.secondaryDeep
        else -> palette.primaryGlow
    }
    val cyanAccent = when (stage) {
        HudStage.ERROR -> CrimsonSignal.copy(alpha = 0.72f)
        HudStage.PAUSED -> AmberCaution.copy(alpha = 0.72f)
        else -> palette.accentGlow
    }
    val haloTint = coreBlue.copy(alpha = if (stage != HudStage.IDLE) 0.36f else 0.22f)

    BoxWithConstraints(
        contentAlignment = Alignment.Center,
        modifier = Modifier.fillMaxWidth()
    ) {
        val orbSize = (maxWidth * 0.62f).coerceIn(212.dp, 268.dp)

        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(orbSize)
                .clip(CircleShape)
                .pointerInput(stage) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val quickRelease = withTimeoutOrNull(240L) {
                            waitForUpOrCancellation()
                        }
                        if (quickRelease != null) {
                            onTap()
                        } else if (down.pressed) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onPushToTalkStart()
                            waitForUpOrCancellation()
                            onPushToTalkRelease()
                        }
                    }
                }
                .testTag("hologram_orb_button")
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val radius = size.minDimension / 2f
                val center = Offset(size.width / 2f, size.height / 2f)
                val voiceBoost = voiceLevel * 0.16f
                val breath = pulse + voiceBoost

                // Outer luminous blue hologram halo
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            haloTint,
                            cyanAccent.copy(alpha = 0.16f + voiceLevel * 0.10f),
                            Color.Transparent
                        ),
                        center = center,
                        radius = radius * breath
                    ),
                    radius = radius,
                    center = center
                )

                // Expanding concentric sonar waves during Listening / Working
                if (isListening || isWorking) {
                    val p1 = stageCycle
                    val p2 = (stageCycle + 0.5f) % 1f
                    listOf(p1, p2).forEach { progress ->
                        val ringRadius = radius * (0.46f + progress * 0.50f)
                        val ringAlpha = (1f - progress) * if (isListening) 0.56f else 0.32f
                        drawCircle(
                            color = cyanAccent.copy(alpha = ringAlpha),
                            radius = ringRadius,
                            center = center,
                            style = Stroke(width = (3.4f - progress * 1.8f).dp.toPx())
                        )
                    }
                }

                // Counter-rotating dashed hologram outer ring
                rotate(degrees = spinOuter, pivot = center) {
                    drawCircle(
                        color = cyanAccent.copy(alpha = 0.78f),
                        radius = radius * 0.87f * (0.98f + voiceBoost * 0.22f),
                        center = center,
                        style = Stroke(
                            width = 3.5.dp.toPx(),
                            cap = StrokeCap.Round,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(42f, 22f, 12f, 22f), 0f)
                        )
                    )
                }

                // Orbiting radial frequency waveform bars
                val barCount = 44
                val barBaseRadius = radius * 0.64f
                val orbitOffsetRad = (spinOuter * 0.25f) * (PI / 180.0).toFloat()
                val stepRad = (2.0 * PI / barCount).toFloat()

                for (i in 0 until barCount) {
                    val angle = i * stepRad + orbitOffsetRad
                    val cosA = cos(angle)
                    val sinA = sin(angle)
                    val harmonic = (
                        0.55f +
                            0.28f * sin(angle * 3f + wavePhase * 2f) +
                            0.17f * cos(angle * 5f - wavePhase * 3f)
                        ).coerceIn(0.18f, 1.0f)

                    val activeGain = when {
                        isListening -> (0.32f + voiceLevel * 0.68f) * harmonic
                        isWorking || isThinking -> 0.28f * harmonic
                        else -> 0.08f
                    }
                    val barLen = radius * (0.03f + 0.17f * activeGain * (0.25f + 0.75f * listeningBlend))
                    val innerR = barBaseRadius - barLen * 0.22f
                    val outerR = barBaseRadius + barLen
                    val barColor = if (i % 2 == 0) cyanAccent else coreBlue
                    val barAlpha = if (isListening) (0.55f + 0.42f * activeGain) else if (isWorking || isThinking) 0.55f else 0.30f

                    drawLine(
                        color = barColor.copy(alpha = barAlpha.coerceIn(0f, 1f)),
                        start = Offset(center.x + cosA * innerR, center.y + sinA * innerR),
                        end = Offset(center.x + cosA * outerR, center.y + sinA * outerR),
                        strokeWidth = if (isListening) 3.4.dp.toPx() else 2.4.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }

                // Inner rotating orbital ring
                rotate(degrees = spinInner, pivot = center) {
                    drawCircle(
                        color = coreBlue.copy(alpha = 0.85f),
                        radius = radius * 0.56f,
                        center = center,
                        style = Stroke(
                            width = 2.5.dp.toPx(),
                            cap = StrokeCap.Round,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(28f, 18f), 0f)
                        )
                    )
                }

                // Glowing blue hologram energy core
                val coreRadius = radius * 0.42f * breath
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            Color.White,
                            cyanAccent.copy(alpha = 0.46f + voiceLevel * 0.16f),
                            coreBlue.copy(alpha = 0.90f)
                        ),
                        center = center,
                        radius = coreRadius
                    ),
                    radius = coreRadius,
                    center = center
                )

                // Stage 3 (Thinking): diagonal glossy light shimmer sweep across core
                if (isThinking) {
                    val sweepShift = (-1.1f + 2.2f * stageCycle) * coreRadius * 2f
                    drawCircle(
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.Transparent,
                                Color.White.copy(alpha = 0.72f),
                                Color.Transparent
                            ),
                            start = Offset(center.x + sweepShift - coreRadius, center.y - coreRadius),
                            end = Offset(center.x + sweepShift + coreRadius, center.y + coreRadius)
                        ),
                        radius = coreRadius,
                        center = center
                    )
                }

                // Crisp hologram rim
                drawCircle(
                    color = coreBlue,
                    radius = coreRadius,
                    center = center,
                    style = Stroke(width = 2.6.dp.toPx())
                )
            }

            Icon(
                imageVector = when (stage) {
                    HudStage.PAUSED -> Icons.Default.Pause
                    HudStage.ERROR -> Icons.Default.PriorityHigh
                    HudStage.DONE -> Icons.Default.Check
                    HudStage.WORKING -> Icons.Default.Stop
                    HudStage.LISTENING -> Icons.Default.GraphicEq
                    HudStage.THINKING -> Icons.Default.GraphicEq
                    HudStage.IDLE -> Icons.Default.Mic
                },
                contentDescription = when (stage) {
                    HudStage.PAUSED -> "Paused"
                    HudStage.ERROR -> "Error"
                    HudStage.DONE -> "Done"
                    HudStage.WORKING, HudStage.THINKING -> "Stop agent"
                    HudStage.LISTENING -> "Stop listening"
                    HudStage.IDLE -> "Tap or hold hologram to speak"
                },
                tint = coreBlue,
                modifier = Modifier.size(36.dp)
            )
        }
    }
}

@Composable
private fun HoloIconChip(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean,
    warning: Boolean = false,
    testTag: String,
    onClick: () -> Unit
) {
    val tint = when {
        warning -> MaterialTheme.colorScheme.tertiary
        active -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val container = when {
        warning -> MaterialTheme.colorScheme.tertiaryContainer
        active -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surface
    }
    Surface(
        onClick = onClick,
        modifier = Modifier.size(48.dp).testTag(testTag),
        shape = CircleShape,
        color = container,
        shadowElevation = if (active) 3.dp else 1.dp,
        border = BorderStroke(
            1.dp,
            if (active || warning) tint.copy(alpha = 0.6f) else MaterialTheme.colorScheme.outline
        )
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun CommandTypingBar(
    value: String,
    onValueChange: (String) -> Unit,
    isListening: Boolean,
    isRunning: Boolean,
    onToggleVoice: () -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val dispatchSend = {
        if (value.isNotBlank() && !isRunning) {
            keyboardController?.hide()
            focusManager.clearFocus()
            onSend()
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 4.dp,
        border = BorderStroke(
            1.dp,
            if (isListening) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outline
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IconButton(
                onClick = onToggleVoice,
                modifier = Modifier.testTag("voice_mic_button"),
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = if (isListening) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    },
                    contentColor = if (isListening) {
                        MaterialTheme.colorScheme.onSecondary
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    }
                )
            ) {
                Icon(
                    imageVector = if (isListening) Icons.Default.MicOff else Icons.Default.Mic,
                    contentDescription = if (isListening) "Stop listening" else "Speak",
                    modifier = Modifier.size(20.dp)
                )
            }

            OutlinedTextField(
                value = value,
                onValueChange = { updated ->
                    if (updated.contains('\n')) {
                        val cleaned = updated.replace("\n", "").trim()
                        onValueChange(cleaned)
                        if (cleaned.isNotBlank() && !isRunning) {
                            keyboardController?.hide()
                            focusManager.clearFocus()
                            onSend()
                        }
                    } else {
                        onValueChange(updated)
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyUp &&
                            (event.key == Key.Enter || event.key == Key.NumPadEnter)
                        ) {
                            dispatchSend()
                            true
                        } else {
                            false
                        }
                    }
                    .testTag("command_input_field"),
                placeholder = {
                    Text(
                        text = "Ask JARVIS...",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = { dispatchSend() }
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color.Transparent,
                    unfocusedBorderColor = Color.Transparent,
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent
                )
            )

            if (isRunning) {
                IconButton(
                    onClick = onStop,
                    modifier = Modifier.testTag("console_stop_button"),
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.Stop,
                        contentDescription = "Emergency Stop",
                        modifier = Modifier.size(22.dp)
                    )
                }
            } else {
                IconButton(
                    onClick = dispatchSend,
                    enabled = value.isNotBlank(),
                    modifier = Modifier.testTag("run_command_button"),
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                        disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send command",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
