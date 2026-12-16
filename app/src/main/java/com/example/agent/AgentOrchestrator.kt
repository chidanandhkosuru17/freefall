package com.example.agent

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.ai.AgentPromptBuilder
import com.example.ai.ByomHttpClient
import com.example.ai.GeminiAiClient
import com.example.ai.ModelRouter
import com.example.data.local.ActionStepEntity
import com.example.data.local.AuditRepository
import com.example.data.local.FreefallDatabase
import com.example.data.local.SecureKeyStore
import com.example.data.local.SettingsRepository
import com.example.model.AgentAction
import com.example.model.AgentActionType
import com.example.model.AgentMode
import com.example.model.AgentStatus
import com.example.model.DoctorReport
import com.example.model.ModelProviderConfig
import com.example.model.OfflineDemoStep
import com.example.model.ProviderType
import com.example.model.RiskCategory
import com.example.model.SafetyGateRequest
import com.example.model.SafetyGateUserChoice
import com.example.model.TargetReticleVisual
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

object FreefallRuntime {
    @Volatile
    private var db: FreefallDatabase? = null
    @Volatile
    private var secureKeyStore: SecureKeyStore? = null
    @Volatile
    private var settingsRepo: SettingsRepository? = null
    @Volatile
    private var auditRepo: AuditRepository? = null
    @Volatile
    private var screenMgr: ScreenCaptureManager? = null
    @Volatile
    private var voiceMgr: VoiceInputManager? = null
    @Volatile
    private var wakeEngine: WakeWordEngine? = null
    @Volatile
    private var orchestratorInstance: AgentOrchestrator? = null

    fun database(context: Context): FreefallDatabase =
        db ?: synchronized(this) { db ?: FreefallDatabase.getInstance(context).also { db = it } }

    fun settingsRepository(context: Context): SettingsRepository =
        settingsRepo ?: synchronized(this) {
            val ks = secureKeyStore ?: SecureKeyStore(context).also { secureKeyStore = it }
            settingsRepo ?: SettingsRepository(context, ks).also { settingsRepo = it }
        }

    fun auditRepository(context: Context): AuditRepository =
        auditRepo ?: synchronized(this) {
            auditRepo ?: AuditRepository(database(context).sessionDao()).also { auditRepo = it }
        }

    fun screenCaptureManager(context: Context): ScreenCaptureManager =
        screenMgr ?: synchronized(this) {
            screenMgr ?: ScreenCaptureManager(context.applicationContext).also { screenMgr = it }
        }

    fun voiceInputManager(context: Context): VoiceInputManager =
        voiceMgr ?: synchronized(this) {
            voiceMgr ?: VoiceInputManager(context.applicationContext).also { voiceMgr = it }
        }

    fun wakeWordEngine(context: Context): WakeWordEngine =
        wakeEngine ?: synchronized(this) {
            wakeEngine ?: WakeWordEngine(context.applicationContext).also { wakeEngine = it }
        }

    fun orchestrator(context: Context): AgentOrchestrator =
        orchestratorInstance ?: synchronized(this) {
            val appCtx = context.applicationContext
            val settings = settingsRepository(appCtx)
            val audit = auditRepository(appCtx)
            val screen = screenCaptureManager(appCtx)
            val voice = voiceInputManager(appCtx)
            val wake = wakeWordEngine(appCtx)
            val router = ModelRouter(GeminiAiClient(), ByomHttpClient(), settings)
            orchestratorInstance ?: AgentOrchestrator(
                context = appCtx,
                settingsRepository = settings,
                auditRepository = audit,
                screenCaptureManager = screen,
                voiceInputManager = voice,
                wakeWordEngine = wake,
                modelRouter = router
            ).also { orchestratorInstance = it }
        }
}

class AgentOrchestrator(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val auditRepository: AuditRepository,
    private val screenCaptureManager: ScreenCaptureManager,
    private val voiceInputManager: VoiceInputManager,
    val wakeWordEngine: WakeWordEngine,
    val modelRouter: ModelRouter
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val phoneExecutor = PhoneActionExecutor(context)

    private val _status = MutableStateFlow<AgentStatus>(AgentStatus.Idle)
    val status: StateFlow<AgentStatus> = _status.asStateFlow()

    private val _overlayVisible = MutableStateFlow(false)
    val overlayVisible: StateFlow<Boolean> = _overlayVisible.asStateFlow()

    private val _backgroundServiceEnabled = MutableStateFlow(true)
    val backgroundServiceEnabled: StateFlow<Boolean> = _backgroundServiceEnabled.asStateFlow()

    private var activeRunJob: Job? = null
    private var pendingSafetyDeferred: CompletableDeferred<SafetyGateUserChoice>? = null
    val spokenReplyManager = SpokenReplyManager(context)

    val overlayController = OverlayHudController(
        context = context,
        onLogoTap = { handleFloatingLogoTap() },
        onLogoLongPress = { openMainAppFromOverlay() },
        onLogoPressStart = { startPushToTalkFromOverlay() },
        onLogoPressRelease = { releasePushToTalk() },
        onStopFromPill = { emergencyStop("HUD Pill Stop") },
        onSafetyChoice = { choice -> resolveSafetyGate(choice) }
    )

    val mcpServer = McpLocalServer(
        onRunTaskFromMcp = { goal -> startTask(goal = goal, source = "MCP") },
        onEmergencyStopFromMcp = { reason -> emergencyStop(reason) },
        onSetDryRunFromMcp = { enabled ->
            scope.launch { settingsRepository.setDryRun(enabled) }
        },
        onReadScreenState = {
            val a11y = FreefallAccessibilityService.instance.value
            val (pkg, nodes) = a11y?.captureUiTree() ?: ("unavailable" to emptyList())
            JSONObject().apply {
                put("accessibilityConnected", a11y != null)
                put("foregroundPackage", pkg)
                put("screenCaptureReady", screenCaptureManager.isReady.value)
                put("agentStatus", _status.value.toString())
                put("nodeCount", nodes.size)
                put("nodes", JSONArray().apply {
                    nodes.take(15).forEach { n ->
                        put(JSONObject().put("text", n.text).put("desc", n.contentDescription).put("cx", n.centerXNorm).put("cy", n.centerYNorm))
                    }
                })
            }
        }
    )

    init {
        FreefallAccessibilityService.onPanicStopCallback = { reason ->
            emergencyStop(reason)
        }
        scope.launch {
            settingsRepository.safetyPolicy.collect { policy ->
                FreefallAccessibilityService.volumePanicEnabled = policy.volumePanicEnabled
                if (_overlayVisible.value) {
                    overlayController.showOrUpdateHud(_status.value, policy.dryRunEnabled)
                }
            }
        }
        scope.launch {
            settingsRepository.backgroundServiceEnabled.collect { bgEnabled ->
                _backgroundServiceEnabled.value = bgEnabled
                if (bgEnabled) {
                    val wakeCfg = settingsRepository.wakeWordConfig.first()
                    if (!wakeCfg.enabled) {
                        startForegroundBaseService("Active in background • Tap logo for voice")
                    }
                } else if (!screenCaptureManager.isReady.value && !settingsRepository.wakeWordConfig.first().enabled) {
                    runCatching {
                        context.startService(
                            Intent(context, FreefallAgentService::class.java).apply {
                                action = FreefallAgentService.ACTION_STOP_SERVICE
                            }
                        )
                    }
                }
            }
        }
        scope.launch {
            settingsRepository.overlayHudEnabled.collect { hudWanted ->
                if (hudWanted && overlayController.canDrawOverlays()) {
                    _overlayVisible.value = true
                    val policy = settingsRepository.safetyPolicy.first()
                    overlayController.showOrUpdateHud(_status.value, policy.dryRunEnabled)
                } else if (!hudWanted) {
                    _overlayVisible.value = false
                    overlayController.hideAll()
                }
            }
        }
        scope.launch {
            settingsRepository.wakeWordConfig.collect { wakeCfg ->
                wakeWordEngine.configure(
                    enabled = wakeCfg.enabled,
                    wakePhrase = wakeCfg.wakePhrase,
                    chime = wakeCfg.chimeEnabled,
                    onWakeDetected = { inlineCommand ->
                        handleWakeTriggered(inlineCommand)
                    }
                )
                if (wakeCfg.enabled) {
                    startWakeForegroundService(wakeCfg.wakePhrase)
                }
            }
        }
        scope.launch {
            settingsRepository.voiceSettings.collect { voiceCfg ->
                voiceInputManager.configureVoiceOptions(
                    languageTag = voiceCfg.sttLanguage,
                    whisperLocalEnabled = voiceCfg.whisperLocalEnabled,
                    whisperLocalUrl = voiceCfg.whisperLocalUrl
                )
            }
        }
        scope.launch {
            voiceInputManager.voiceState.collect { vs ->
                when (vs) {
                    is VoiceState.Listening -> {
                        if (activeRunJob?.isActive != true) {
                            updateStatus(AgentStatus.Listening(vs.partialText))
                        }
                    }
                    is VoiceState.Error -> {
                        if (_status.value is AgentStatus.Listening) {
                            updateStatus(AgentStatus.Error(vs.message))
                            wakeWordEngine.resumeAfterAgent()
                        }
                    }
                    else -> Unit
                }
            }
        }
    }

    fun shouldStayAliveInBackground(): Boolean =
        _backgroundServiceEnabled.value || _overlayVisible.value || screenCaptureManager.isReady.value

    fun onBackgroundServiceStoppedFromNotification() {
        _overlayVisible.value = false
        _backgroundServiceEnabled.value = false
        overlayController.hideAll()
        scope.launch {
            settingsRepository.setBackgroundServiceEnabled(false)
            settingsRepository.setOverlayHudEnabled(false)
        }
    }

    fun setBackgroundServiceEnabled(enabled: Boolean) {
        _backgroundServiceEnabled.value = enabled
        scope.launch {
            settingsRepository.setBackgroundServiceEnabled(enabled)
            if (enabled) {
                val wakeCfg = settingsRepository.wakeWordConfig.first()
                if (wakeCfg.enabled) {
                    startWakeForegroundService(wakeCfg.wakePhrase)
                } else {
                    startForegroundBaseService("Active in background • Tap logo for voice")
                }
                if (settingsRepository.overlayHudEnabled.first() && overlayController.canDrawOverlays()) {
                    _overlayVisible.value = true
                    val policy = settingsRepository.safetyPolicy.first()
                    overlayController.showOrUpdateHud(_status.value, policy.dryRunEnabled)
                }
            } else {
                val wakeCfg = settingsRepository.wakeWordConfig.first()
                if (!wakeCfg.enabled && !screenCaptureManager.isReady.value && !_overlayVisible.value) {
                    runCatching {
                        context.startService(
                            Intent(context, FreefallAgentService::class.java).apply {
                                action = FreefallAgentService.ACTION_STOP_SERVICE
                            }
                        )
                    }
                }
            }
        }
    }

    fun syncBackgroundAndOverlayOnResume() {
        scope.launch {
            val bgWanted = settingsRepository.backgroundServiceEnabled.first()
            val hudWanted = settingsRepository.overlayHudEnabled.first()
            val wakeCfg = settingsRepository.wakeWordConfig.first()
            _backgroundServiceEnabled.value = bgWanted

            if (bgWanted) {
                if (wakeCfg.enabled) {
                    startWakeForegroundService(wakeCfg.wakePhrase)
                } else {
                    startForegroundBaseService("Active in background • Tap logo for voice")
                }
            }

            if (hudWanted && overlayController.canDrawOverlays()) {
                _overlayVisible.value = true
                val policy = settingsRepository.safetyPolicy.first()
                overlayController.showOrUpdateHud(_status.value, policy.dryRunEnabled)
            } else if (!overlayController.canDrawOverlays()) {
                _overlayVisible.value = false
                overlayController.hideAll()
            }
        }
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        scope.launch {
            settingsRepository.setWakeWordEnabled(enabled)
            if (!enabled) {
                val intent = Intent(context, FreefallAgentService::class.java).apply {
                    action = FreefallAgentService.ACTION_STOP_WAKE_LISTENER
                }
                runCatching { context.startService(intent) }
            }
        }
    }

    fun refreshWakeListenerAfterPermission() {
        scope.launch {
            val cfg = settingsRepository.wakeWordConfig.first()
            if (cfg.enabled) {
                wakeWordEngine.configure(
                    enabled = true,
                    wakePhrase = cfg.wakePhrase,
                    chime = cfg.chimeEnabled,
                    onWakeDetected = { inlineCommand -> handleWakeTriggered(inlineCommand) }
                )
                startWakeForegroundService(cfg.wakePhrase)
            }
        }
    }

    private fun handleWakeTriggered(inlineCommand: String) {
        if (inlineCommand.isNotBlank()) {
            startTask(goal = inlineCommand, source = "WAKE_WORD")
        } else {
            updateStatus(AgentStatus.Listening(""))
            voiceInputManager.startListening(delayMs = 260L) { transcript ->
                if (transcript.isNotBlank()) {
                    startTask(goal = transcript, source = "WAKE_WORD")
                } else {
                    updateStatus(AgentStatus.Idle)
                    wakeWordEngine.resumeAfterAgent()
                }
            }
        }
    }

    private fun startWakeForegroundService(wakePhrase: String) {
        val intent = Intent(context, FreefallAgentService::class.java).apply {
            action = FreefallAgentService.ACTION_START_WAKE_LISTENER
            putExtra(FreefallAgentService.EXTRA_WAKE_PHRASE, wakePhrase)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    fun setOverlayEnabled(enabled: Boolean) {
        _overlayVisible.value = enabled
        scope.launch {
            settingsRepository.setOverlayHudEnabled(enabled)
            val policy = settingsRepository.safetyPolicy.first()
            if (enabled && overlayController.canDrawOverlays()) {
                startForegroundBaseService("Active in background • Tap logo for voice")
                overlayController.showOrUpdateHud(_status.value, policy.dryRunEnabled)
            } else {
                overlayController.hideAll()
            }
        }
    }

    fun handleFloatingLogoTap() {
        val current = _status.value
        if (current is AgentStatus.Listening) {
            voiceInputManager.stopListening()
            updateStatus(AgentStatus.Idle)
            wakeWordEngine.resumeAfterAgent()
            return
        }
        if (current.isActive) {
            emergencyStop("Floating Logo Stop")
            return
        }
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(MainActivity.EXTRA_REQUEST_MIC, true)
            }
            runCatching { context.startActivity(intent) }
            return
        }
        toggleVoiceCommandFromOverlay()
    }

    fun openMainAppFromOverlay() {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { context.startActivity(intent) }
    }

    fun startPushToTalkFromOverlay() {
        spokenReplyManager.stopImmediately()
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(MainActivity.EXTRA_REQUEST_MIC, true)
            }
            runCatching { context.startActivity(intent) }
            return
        }
        startPushToTalk()
    }

    fun startPushToTalk(onTranscriptCaptured: ((String) -> Unit)? = null) {
        spokenReplyManager.stopImmediately()
        val wasWakeArmed = wakeWordEngine.state.value !is com.example.model.WakeWordState.Disabled
        wakeWordEngine.pauseForAgent()
        updateStatus(AgentStatus.Listening(""))
        voiceInputManager.startPushToTalk(delayMs = if (wasWakeArmed) 220L else 0L) { transcript ->
            if (transcript.isNotBlank()) {
                onTranscriptCaptured?.invoke(transcript)
                startTask(goal = transcript, source = "PUSH_TO_TALK")
            } else {
                updateStatus(AgentStatus.Idle)
                wakeWordEngine.resumeAfterAgent()
            }
        }
    }

    fun releasePushToTalk() {
        voiceInputManager.releasePushToTalk()
    }

    suspend fun runDoctorDiagnostics(testLiveModel: Boolean = true): DoctorReport {
        return DoctorDiagnostics.run(
            context = context,
            settingsRepository = settingsRepository,
            screenCaptureManager = screenCaptureManager,
            modelRouter = modelRouter,
            testLiveModel = testLiveModel
        )
    }

    fun toggleVoiceCommandFromOverlay(onTranscriptCaptured: ((String) -> Unit)? = null) {
        spokenReplyManager.stopImmediately()
        if (voiceInputManager.voiceState.value is VoiceState.Listening || _status.value is AgentStatus.Listening) {
            voiceInputManager.stopListening()
            updateStatus(AgentStatus.Idle)
            wakeWordEngine.resumeAfterAgent()
            return
        }
        val wasWakeArmed = wakeWordEngine.state.value !is com.example.model.WakeWordState.Disabled
        wakeWordEngine.pauseForAgent()
        updateStatus(AgentStatus.Listening(""))
        voiceInputManager.startListening(delayMs = if (wasWakeArmed) 260L else 0L) { transcript ->
            if (transcript.isNotBlank()) {
                onTranscriptCaptured?.invoke(transcript)
                startTask(goal = transcript, source = "VOICE")
            } else {
                updateStatus(AgentStatus.Idle)
                wakeWordEngine.resumeAfterAgent()
            }
        }
    }

    fun startTask(goal: String, source: String = "TEXT") {
        val cleanGoal = goal.trim()
        if (cleanGoal.isEmpty()) return

        wakeWordEngine.pauseForAgent()
        activeRunJob?.cancel()
        pendingSafetyDeferred?.cancel()

        activeRunJob = scope.launch {
            spokenReplyManager.stopImmediately()
            val policy = settingsRepository.safetyPolicy.first()
            val activeMode = settingsRepository.agentMode.first()
            val voiceCfg = settingsRepository.voiceSettings.first()
            val activeType = settingsRepository.activeProviderType.first()
            val configs = settingsRepository.providerConfigs.first()
            val providerConfig = configs[activeType] ?: ModelProviderConfig()
            val targetPkg = settingsRepository.targetAppPackage.first()

            if (overlayController.canDrawOverlays()) {
                _overlayVisible.value = true
                startForegroundBaseService("Running (${activeMode.label}): $cleanGoal")
            }

            FreefallAccessibilityService.isAgentSessionRunning = true
            val sessionId = auditRepository.startSession(
                goal = cleanGoal,
                providerLabel = providerConfig.providerType.label,
                modelId = providerConfig.modelId,
                isDryRun = activeMode == AgentMode.DRY_RUN || activeMode == AgentMode.GUIDE,
                isDemo = false,
                source = source
            )

            val installedApps = phoneExecutor.loadLaunchableApps()
            val matchedContacts = ContactsLookupHelper.findContactsMatchingGoal(context, cleanGoal)
            val history = mutableListOf<String>()
            var finalOutcome = "COMPLETED"

            try {
                if (!targetPkg.isNullOrBlank() && activeMode != AgentMode.DRY_RUN && activeMode != AgentMode.GUIDE) {
                    phoneExecutor.launchApp(targetPkg)
                    delay(1000L)
                }

                for (stepIndex in 1..MAX_STEPS) {
                    val livePolicy = settingsRepository.safetyPolicy.first()
                    val liveMode = settingsRepository.agentMode.first()
                    val liveVoice = settingsRepository.voiceSettings.first()
                    val a11y = FreefallAccessibilityService.instance.value
                    updateStatus(AgentStatus.Observing(stepIndex, cleanGoal))

                    val (activePkg, uiNodes) = if (a11y != null && livePolicy.observeUiTree) {
                        a11y.captureUiTree()
                    } else {
                        (targetPkg ?: context.packageName) to emptyList()
                    }

                    val rawScreenshot = if (screenCaptureManager.isReady.value) {
                        screenCaptureManager.captureBitmap()
                    } else {
                        null
                    }
                    val frameEval = screenCaptureManager.evaluateFramePrivacyAndDiff(
                        bitmap = rawScreenshot,
                        foregroundPackage = activePkg,
                        excludedPackages = livePolicy.excludedCapturePackages
                    )

                    val sendBitmap = if (!frameEval.excludedByPrivacy && (frameEval.changedSinceLast || stepIndex == 1)) {
                        rawScreenshot
                    } else {
                        rawScreenshot?.recycle()
                        null
                    }
                    val imageBase64 = sendBitmap?.let { encodeFullJpegBase64(it) }
                    val thumbBase64 = sendBitmap?.let { screenCaptureManager.encodeThumbnailBase64(it) }

                    val promptJson = AgentPromptBuilder.buildStepPrompt(
                        goal = cleanGoal,
                        stepIndex = stepIndex,
                        activePackage = activePkg,
                        uiNodes = uiNodes,
                        installedApps = installedApps,
                        matchedContacts = matchedContacts,
                        previousActions = history,
                        hasScreenshot = sendBitmap != null && providerConfig.visionEnabled,
                        accessibilityConnected = a11y != null,
                        mode = liveMode.name,
                        userLanguage = liveVoice.sttLanguage,
                        screenFrameTimestampMs = frameEval.frameTimestampMs,
                        frameChanged = frameEval.changedSinceLast,
                        frameExcludedByPrivacy = frameEval.excludedByPrivacy
                    )

                    updateStatus(AgentStatus.Thinking(stepIndex, providerConfig.providerType.label))
                    val (action, payload) = modelRouter.planNextStep(
                        config = providerConfig,
                        stepPromptJson = promptJson,
                        screenshot = sendBitmap,
                        imageBase64 = imageBase64,
                        thumbnailBase64 = thumbBase64,
                        onStreamSnippet = { snippet ->
                            updateStatus(
                                AgentStatus.Thinking(
                                    stepIndex = stepIndex,
                                    providerLabel = providerConfig.providerType.label,
                                    streamingSnippet = snippet.takeLast(140)
                                )
                            )
                        }
                    )
                    sendBitmap?.recycle()

                    if (action.action == AgentActionType.DONE) {
                        auditRepository.recordStep(
                            ActionStepEntity(
                                sessionId = sessionId,
                                stepIndex = stepIndex,
                                targetPackage = activePkg,
                                actionType = action.action.name,
                                targetLabel = action.targetLabel ?: "Goal Complete",
                                xNorm = null,
                                yNorm = null,
                                reasoning = action.reasoning,
                                riskCategory = RiskCategory.NONE.name,
                                riskReason = "Completed",
                                outcome = "EXECUTED",
                                latencyMs = payload.latencyMs,
                                requestPayloadJson = payload.requestJson,
                                rawResponseJson = payload.rawResponseJson,
                                thumbnailBase64 = payload.thumbnailBase64
                            )
                        )
                        updateStatus(AgentStatus.Completed(action.reasoning, stepIndex))
                        if (liveVoice.speakReplies) {
                            spokenReplyManager.speak(
                                text = action.reasoning,
                                languageTag = liveVoice.sttLanguage,
                                useOpenAiTts = liveVoice.useOpenAiTts,
                                openAiApiKey = settingsRepository.readStoredApiKey(ProviderType.OPENAI)
                            )
                        }
                        finalOutcome = if (liveMode == AgentMode.DRY_RUN || liveMode == AgentMode.GUIDE) "DRY_RUN" else "COMPLETED"
                        break
                    }

                    if (action.action == AgentActionType.FAIL) {
                        auditRepository.recordStep(
                            ActionStepEntity(
                                sessionId = sessionId,
                                stepIndex = stepIndex,
                                targetPackage = activePkg,
                                actionType = action.action.name,
                                targetLabel = action.targetLabel ?: "Failed",
                                xNorm = null,
                                yNorm = null,
                                reasoning = action.reasoning,
                                riskCategory = RiskCategory.NONE.name,
                                riskReason = "Model reported impossibility",
                                outcome = "FAILED",
                                latencyMs = payload.latencyMs,
                                requestPayloadJson = payload.requestJson,
                                rawResponseJson = payload.rawResponseJson,
                                thumbnailBase64 = payload.thumbnailBase64
                            )
                        )
                        updateStatus(AgentStatus.Error(action.reasoning))
                        if (liveVoice.speakReplies) {
                            spokenReplyManager.speak(
                                text = action.reasoning,
                                languageTag = liveVoice.sttLanguage,
                                useOpenAiTts = liveVoice.useOpenAiTts,
                                openAiApiKey = settingsRepository.readStoredApiKey(ProviderType.OPENAI)
                            )
                        }
                        finalOutcome = "ERROR"
                        break
                    }

                    if (liveMode == AgentMode.GUIDE) {
                        val guideReticle = TargetReticleVisual(
                            xNorm = action.xNorm ?: 0.5f,
                            yNorm = action.yNorm ?: 0.5f,
                            endXNorm = action.endXNorm,
                            endYNorm = action.endYNorm,
                            label = action.targetLabel ?: action.action.name,
                            isDryRun = false,
                            isGuide = true,
                            guideNote = action.reasoning
                        )
                        updateStatus(
                            AgentStatus.DryRunPreview(
                                stepIndex = stepIndex,
                                summary = "Guide: ${action.targetLabel ?: action.action.name}",
                                reticle = guideReticle
                            )
                        )
                        if (liveVoice.speakReplies) {
                            spokenReplyManager.speak(
                                text = action.reasoning,
                                languageTag = liveVoice.sttLanguage,
                                useOpenAiTts = liveVoice.useOpenAiTts,
                                openAiApiKey = settingsRepository.readStoredApiKey(ProviderType.OPENAI)
                            )
                        }
                        auditRepository.recordStep(
                            ActionStepEntity(
                                sessionId = sessionId,
                                stepIndex = stepIndex,
                                targetPackage = activePkg,
                                actionType = action.action.name,
                                targetLabel = action.targetLabel ?: "Guide Point",
                                xNorm = action.xNorm,
                                yNorm = action.yNorm,
                                reasoning = action.reasoning,
                                riskCategory = RiskCategory.NONE.name,
                                riskReason = "Guide mode — never executes",
                                outcome = "GUIDED",
                                latencyMs = payload.latencyMs,
                                requestPayloadJson = payload.requestJson,
                                rawResponseJson = payload.rawResponseJson,
                                thumbnailBase64 = payload.thumbnailBase64
                            )
                        )
                        delay(2000L)
                        updateStatus(AgentStatus.Completed(action.reasoning, stepIndex))
                        finalOutcome = "GUIDED"
                        break
                    }

                    // If UI gesture needed (not a direct Intent action) and Accessibility is OFF, surface clear actionable error
                    if (liveMode != AgentMode.DRY_RUN && !action.action.isDirectIntentAction && a11y == null) {
                        val errMsg = "Accessibility Service is off — enable Touch Agent in Setup"
                        updateStatus(AgentStatus.Error(errMsg))
                        finalOutcome = "ERROR"
                        break
                    }

                    val decision = SafetyClassifier.evaluate(
                        action = action,
                        activePackage = activePkg,
                        uiNodes = uiNodes,
                        policy = livePolicy,
                        scopedTargetPackage = targetPkg
                    )

                    var stepOutcome = if (liveMode == AgentMode.DRY_RUN || livePolicy.dryRunEnabled) "DRY_RUN" else "EXECUTED"
                    var effectiveDryRun = liveMode == AgentMode.DRY_RUN || livePolicy.dryRunEnabled

                    if (decision.requiresConfirmation) {
                        val gateRequest = SafetyGateRequest(stepIndex, action, decision, activePkg)
                        updateStatus(AgentStatus.AwaitingSafety(gateRequest))
                        if (!overlayController.canDrawOverlays()) {
                            bringAppToFrontForSafetyGate()
                        }
                        val deferred = CompletableDeferred<SafetyGateUserChoice>()
                        pendingSafetyDeferred = deferred
                        val userChoice = deferred.await()
                        pendingSafetyDeferred = null

                        when (userChoice) {
                            SafetyGateUserChoice.APPROVE_ONCE -> {
                                stepOutcome = if (livePolicy.dryRunEnabled) "DRY_RUN" else "APPROVED"
                            }
                            SafetyGateUserChoice.SWITCH_DRY_RUN -> {
                                settingsRepository.setDryRun(true)
                                effectiveDryRun = true
                                stepOutcome = "DRY_RUN"
                            }
                            SafetyGateUserChoice.DENY_HALT -> {
                                auditRepository.recordStep(
                                    ActionStepEntity(
                                        sessionId = sessionId,
                                        stepIndex = stepIndex,
                                        targetPackage = activePkg,
                                        actionType = action.action.name,
                                        targetLabel = action.targetLabel ?: "Blocked",
                                        xNorm = action.xNorm,
                                        yNorm = action.yNorm,
                                        reasoning = action.reasoning,
                                        riskCategory = decision.category.name,
                                        riskReason = decision.reason,
                                        outcome = "DENIED",
                                        latencyMs = payload.latencyMs,
                                        requestPayloadJson = payload.requestJson,
                                        rawResponseJson = payload.rawResponseJson,
                                        thumbnailBase64 = payload.thumbnailBase64
                                    )
                                )
                                finalOutcome = "HALTED"
                                updateStatus(AgentStatus.Halted("Denied at Safety Gate (${decision.category.label})"))
                                break
                            }
                        }
                    }

                    val reticle = action.xNorm?.let { x ->
                        action.yNorm?.let { y ->
                            TargetReticleVisual(
                                xNorm = x,
                                yNorm = y,
                                endXNorm = action.endXNorm,
                                endYNorm = action.endYNorm,
                                label = action.targetLabel ?: action.action.name,
                                isDryRun = effectiveDryRun
                            )
                        }
                    }

                    var execMessage = "${action.action.name} → ${action.targetLabel ?: "target"}"
                    if (effectiveDryRun) {
                        updateStatus(
                            AgentStatus.DryRunPreview(
                                stepIndex = stepIndex,
                                summary = execMessage,
                                reticle = reticle
                            )
                        )
                        delay(1100L)
                    } else {
                        updateStatus(
                            AgentStatus.Acting(
                                stepIndex = stepIndex,
                                summary = execMessage,
                                reticle = reticle
                            )
                        )
                        delay(250L)
                        val (ok, detail) = executeActionOnDevice(a11y, action)
                        execMessage = if (ok) detail else "FAILED: $detail"
                        if (!ok) {
                            Log.w(TAG, "Action execution issue: $detail")
                        }
                        // Give external apps time to open and settle before next observation
                        delay(if (action.action.isDirectIntentAction) 1400L else 700L)

                        history.add("Step $stepIndex: $execMessage")
                        auditRepository.recordStep(
                            ActionStepEntity(
                                sessionId = sessionId,
                                stepIndex = stepIndex,
                                targetPackage = activePkg,
                                actionType = action.action.name,
                                targetLabel = action.targetLabel ?: action.action.name,
                                xNorm = action.xNorm,
                                yNorm = action.yNorm,
                                reasoning = action.reasoning,
                                riskCategory = decision.category.name,
                                riskReason = decision.reason,
                                outcome = if (ok) stepOutcome else "FAILED",
                                latencyMs = payload.latencyMs,
                                requestPayloadJson = payload.requestJson,
                                rawResponseJson = payload.rawResponseJson,
                                thumbnailBase64 = payload.thumbnailBase64
                            )
                        )

                        if (action.action in setOf(AgentActionType.CALL_CONTACT, AgentActionType.SEND_SMS)) {
                            if (ok) {
                                updateStatus(AgentStatus.Completed(detail, stepIndex))
                                if (liveVoice.speakReplies) {
                                    spokenReplyManager.speak(
                                        text = detail,
                                        languageTag = liveVoice.sttLanguage,
                                        useOpenAiTts = liveVoice.useOpenAiTts,
                                        openAiApiKey = settingsRepository.readStoredApiKey(ProviderType.OPENAI)
                                    )
                                }
                            } else {
                                finalOutcome = "ERROR"
                                updateStatus(AgentStatus.Error(detail))
                            }
                            break
                        }

                        if (stepIndex == MAX_STEPS) {
                            updateStatus(AgentStatus.Completed("Reached step limit ($MAX_STEPS)", stepIndex))
                        }
                        continue
                    }

                    history.add("Step $stepIndex: $execMessage")
                    auditRepository.recordStep(
                        ActionStepEntity(
                            sessionId = sessionId,
                            stepIndex = stepIndex,
                            targetPackage = activePkg,
                            actionType = action.action.name,
                            targetLabel = action.targetLabel ?: action.action.name,
                            xNorm = action.xNorm,
                            yNorm = action.yNorm,
                            reasoning = action.reasoning,
                            riskCategory = decision.category.name,
                            riskReason = decision.reason,
                            outcome = stepOutcome,
                            latencyMs = payload.latencyMs,
                            requestPayloadJson = payload.requestJson,
                            rawResponseJson = payload.rawResponseJson,
                            thumbnailBase64 = payload.thumbnailBase64
                        )
                    )

                    if (stepIndex == MAX_STEPS) {
                        updateStatus(AgentStatus.Completed("Reached step limit ($MAX_STEPS)", stepIndex))
                    }
                }
            } catch (e: CancellationException) {
                finalOutcome = "HALTED"
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Agent execution failed", e)
                finalOutcome = "ERROR"
                updateStatus(AgentStatus.Error(e.localizedMessage ?: "Agent loop error"))
            } finally {
                FreefallAccessibilityService.isAgentSessionRunning = false
                pendingSafetyDeferred?.cancel()
                pendingSafetyDeferred = null
                auditRepository.completeSession(sessionId, finalOutcome)
                wakeWordEngine.resumeAfterAgent()
            }
        }
    }

    fun startOfflineDemo() {
        wakeWordEngine.pauseForAgent()
        activeRunJob?.cancel()
        pendingSafetyDeferred?.cancel()

        activeRunJob = scope.launch {
            FreefallAccessibilityService.isAgentSessionRunning = true
            val policy = settingsRepository.safetyPolicy.first()
            val sessionId = auditRepository.startSession(
                goal = "Offline Sandbox: Draft & send team status message",
                providerLabel = "Offline Demo Sandbox",
                modelId = "local-sandbox-v1",
                isDryRun = true,
                isDemo = true,
                source = "DEMO"
            )

            val demoSteps = listOf(
                OfflineDemoStep(
                    screenContext = "Android Launcher",
                    targetPackage = "com.android.launcher",
                    action = AgentAction(
                        action = AgentActionType.TAP,
                        xNorm = 0.28f,
                        yNorm = 0.64f,
                        targetLabel = "Messages App",
                        reasoning = "Open Messages to compose team update"
                    ),
                    latencyMs = 142L
                ),
                OfflineDemoStep(
                    screenContext = "Messages Inbox",
                    targetPackage = "com.google.android.apps.messaging",
                    action = AgentAction(
                        action = AgentActionType.TYPE,
                        xNorm = 0.48f,
                        yNorm = 0.84f,
                        text = "Shipped Android build — ready for QA!",
                        targetLabel = "Message Composer",
                        reasoning = "Type the requested status update"
                    ),
                    latencyMs = 196L
                ),
                OfflineDemoStep(
                    screenContext = "Messages Composer",
                    targetPackage = "com.google.android.apps.messaging",
                    action = AgentAction(
                        action = AgentActionType.TAP,
                        xNorm = 0.88f,
                        yNorm = 0.84f,
                        targetLabel = "Send Button",
                        reasoning = "Send composed message to recipient",
                        isSensitiveHint = true
                    ),
                    latencyMs = 165L
                )
            )

            var outcome = "DRY_RUN"
            try {
                for ((idx, step) in demoSteps.withIndex()) {
                    val stepNumber = idx + 1
                    updateStatus(AgentStatus.Observing(stepNumber, "Offline Sandbox Demo"))
                    delay(450L)
                    updateStatus(AgentStatus.Thinking(stepNumber, "Offline Demo", "{\"action\":\"${step.action.action.name}\"}"))
                    delay(450L)

                    val decision = SafetyClassifier.evaluate(
                        action = step.action,
                        activePackage = step.targetPackage,
                        uiNodes = emptyList(),
                        policy = policy,
                        scopedTargetPackage = null
                    )

                    var recordedOutcome = "DRY_RUN"
                    if (decision.requiresConfirmation) {
                        updateStatus(
                            AgentStatus.AwaitingSafety(
                                SafetyGateRequest(stepNumber, step.action, decision, step.targetPackage)
                            )
                        )
                        val deferred = CompletableDeferred<SafetyGateUserChoice>()
                        pendingSafetyDeferred = deferred
                        when (deferred.await()) {
                            SafetyGateUserChoice.APPROVE_ONCE -> recordedOutcome = "APPROVED"
                            SafetyGateUserChoice.SWITCH_DRY_RUN -> recordedOutcome = "DRY_RUN"
                            SafetyGateUserChoice.DENY_HALT -> {
                                recordedOutcome = "DENIED"
                                outcome = "HALTED"
                            }
                        }
                        pendingSafetyDeferred = null
                    }

                    val reqJson = JSONObject()
                        .put("goal", "Draft & send team status message")
                        .put("step", stepNumber)
                        .put("screenContext", step.screenContext)
                        .put("foregroundPackage", step.targetPackage)
                        .toString(2)

                    val respJson = JSONObject()
                        .put("action", step.action.action.name)
                        .put("xNorm", step.action.xNorm)
                        .put("yNorm", step.action.yNorm)
                        .put("targetLabel", step.action.targetLabel)
                        .put("reasoning", step.action.reasoning)
                        .put("isSensitiveHint", step.action.isSensitiveHint)
                        .toString(2)

                    auditRepository.recordStep(
                        ActionStepEntity(
                            sessionId = sessionId,
                            stepIndex = stepNumber,
                            targetPackage = step.targetPackage,
                            actionType = step.action.action.name,
                            targetLabel = step.action.targetLabel ?: "Demo",
                            xNorm = step.action.xNorm,
                            yNorm = step.action.yNorm,
                            reasoning = step.action.reasoning,
                            riskCategory = decision.category.name,
                            riskReason = decision.reason,
                            outcome = recordedOutcome,
                            latencyMs = step.latencyMs,
                            requestPayloadJson = reqJson,
                            rawResponseJson = respJson,
                            thumbnailBase64 = null
                        )
                    )

                    if (recordedOutcome == "DENIED") {
                        updateStatus(AgentStatus.Halted("Safety Gate blocked outbound message in Demo"))
                        break
                    }

                    val reticle = step.action.xNorm?.let { x ->
                        step.action.yNorm?.let { y ->
                            TargetReticleVisual(
                                xNorm = x,
                                yNorm = y,
                                label = step.action.targetLabel ?: "Demo",
                                isDryRun = true
                            )
                        }
                    }
                    updateStatus(AgentStatus.DryRunPreview(stepNumber, "${step.action.action.name} → ${step.action.targetLabel}", reticle))
                    delay(950L)

                    if (stepNumber == demoSteps.size) {
                        updateStatus(AgentStatus.Completed("Offline Demo finished with Safety Gate verified", demoSteps.size))
                    }
                }
            } catch (e: CancellationException) {
                outcome = "HALTED"
                throw e
            } finally {
                FreefallAccessibilityService.isAgentSessionRunning = false
                pendingSafetyDeferred?.cancel()
                pendingSafetyDeferred = null
                auditRepository.completeSession(sessionId, outcome)
                wakeWordEngine.resumeAfterAgent()
            }
        }
    }

    fun resolveSafetyGate(choice: SafetyGateUserChoice) {
        pendingSafetyDeferred?.complete(choice)
    }

    fun emergencyStop(reason: String = "Emergency Stop") {
        spokenReplyManager.stopImmediately()
        voiceInputManager.stopListening()
        pendingSafetyDeferred?.complete(SafetyGateUserChoice.DENY_HALT)
        pendingSafetyDeferred = null
        activeRunJob?.cancel()
        activeRunJob = null
        FreefallAccessibilityService.isAgentSessionRunning = false
        updateStatus(AgentStatus.Halted(reason))
        wakeWordEngine.resumeAfterAgent()
    }

    private suspend fun executeActionOnDevice(
        a11y: FreefallAccessibilityService?,
        action: AgentAction
    ): Pair<Boolean, String> {
        return when (action.action) {
            AgentActionType.LAUNCH_APP -> {
                val target = action.targetPackage ?: action.targetLabel.orEmpty()
                phoneExecutor.launchApp(target)
            }
            AgentActionType.CALL_CONTACT -> {
                val who = action.recipient ?: action.targetLabel.orEmpty()
                phoneExecutor.callContact(who)
            }
            AgentActionType.OPEN_WHATSAPP -> {
                phoneExecutor.openWhatsApp(action.recipient ?: action.targetLabel, action.body ?: action.text)
            }
            AgentActionType.SEND_SMS -> {
                phoneExecutor.sendDirectSms(action.recipient ?: action.targetLabel, action.body ?: action.text)
            }
            AgentActionType.SEND_SMS_DRAFT -> {
                phoneExecutor.sendSmsDraft(action.recipient, action.body ?: action.text)
            }
            AgentActionType.SEND_EMAIL -> {
                phoneExecutor.sendEmail(action.recipient, action.subject, action.body ?: action.text)
            }
            AgentActionType.OPEN_SETTINGS_PANEL -> {
                phoneExecutor.openSettingsPanel(action.settingsTarget ?: action.targetLabel)
            }
            AgentActionType.OPEN_URL -> {
                phoneExecutor.openUrl(action.url ?: action.text.orEmpty())
            }
            AgentActionType.TAP -> {
                val ok = a11y?.performSmartTap(action.targetLabel, action.xNorm, action.yNorm) ?: false
                ok to "Tap ${action.targetLabel ?: "element"}"
            }
            AgentActionType.DOUBLE_TAP -> {
                val ok = a11y?.performDoubleTap(action.xNorm ?: 0.5f, action.yNorm ?: 0.5f) ?: false
                ok to "Double tap ${action.targetLabel ?: "element"}"
            }
            AgentActionType.LONG_PRESS -> {
                val ok = a11y?.performSmartLongPress(action.targetLabel, action.xNorm, action.yNorm) ?: false
                ok to "Long press ${action.targetLabel ?: "element"}"
            }
            AgentActionType.TYPE -> {
                val ok = a11y?.performTypeText(
                    text = action.text.orEmpty(),
                    xNorm = action.xNorm,
                    yNorm = action.yNorm,
                    submitAfter = false,
                    targetLabel = action.targetLabel
                ) ?: false
                ok to "Typed '${action.text.orEmpty()}'"
            }
            AgentActionType.TYPE_AND_SUBMIT -> {
                val ok = a11y?.performTypeText(
                    text = action.text.orEmpty(),
                    xNorm = action.xNorm,
                    yNorm = action.yNorm,
                    submitAfter = true,
                    targetLabel = action.targetLabel
                ) ?: false
                ok to "Typed & submitted '${action.text.orEmpty()}'"
            }
            AgentActionType.SCROLL -> {
                val ok = a11y?.performSmartScroll(
                    action.xNorm ?: 0.5f,
                    action.yNorm ?: 0.72f,
                    action.endXNorm ?: 0.5f,
                    action.endYNorm ?: 0.28f
                ) ?: false
                ok to "Scrolled ${action.targetLabel ?: "screen"}"
            }
            AgentActionType.BACK -> (a11y?.performGlobalNavigation(AccessibilityService.GLOBAL_ACTION_BACK) ?: false) to "Pressed Back"
            AgentActionType.HOME -> (a11y?.performGlobalNavigation(AccessibilityService.GLOBAL_ACTION_HOME) ?: false) to "Pressed Home"
            AgentActionType.RECENTS -> (a11y?.performGlobalNavigation(AccessibilityService.GLOBAL_ACTION_RECENTS) ?: false) to "Opened Recents"
            AgentActionType.NOTIFICATIONS -> (a11y?.performGlobalNavigation(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS) ?: false) to "Opened Notifications"
            AgentActionType.QUICK_SETTINGS -> (a11y?.performGlobalNavigation(AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS) ?: false) to "Opened Quick Settings"
            AgentActionType.WAIT, AgentActionType.DONE, AgentActionType.FAIL -> true to action.action.name
        }
    }

    private fun bringAppToFrontForSafetyGate() {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        runCatching { context.startActivity(intent) }
    }

    private fun updateStatus(newStatus: AgentStatus) {
        _status.value = newStatus
        if (_overlayVisible.value && overlayController.canDrawOverlays()) {
            scope.launch {
                val policy = settingsRepository.safetyPolicy.first()
                overlayController.showOrUpdateHud(newStatus, policy.dryRunEnabled)
            }
        }
    }

    private fun startForegroundBaseService(statusText: String) {
        val intent = Intent(context, FreefallAgentService::class.java).apply {
            action = FreefallAgentService.ACTION_START_BASE
            putExtra(FreefallAgentService.EXTRA_STATUS_TEXT, statusText)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.startForegroundService(intent)
        } else {
            context.startService(intent)
        }
    }

    private fun encodeFullJpegBase64(bitmap: Bitmap): String {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 78, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    companion object {
        private const val TAG = "AgentOrchestrator"
        private const val MAX_STEPS = 16
    }
}
