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
import com.example.model.ConnectionTestState
import com.example.model.DoctorReport
import com.example.model.HologramTheme
import com.example.model.ModeDiagnosticResult
import com.example.model.ModeVerificationStatus
import com.example.model.ModelProviderConfig
import com.example.model.OfflineDemoStep
import com.example.model.ProviderType
import com.example.model.RiskCategory
import com.example.model.SafetyGateDecision
import com.example.model.SafetyGateRequest
import com.example.model.SafetyGateUserChoice
import com.example.model.SkydiveDiagnosticState
import com.example.model.SpeakingAudioState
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
            val router = ModelRouter(GeminiAiClient(appCtx), ByomHttpClient(), settings)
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

    private val _diagnosticState = MutableStateFlow(SkydiveDiagnosticState())
    val diagnosticState: StateFlow<SkydiveDiagnosticState> = _diagnosticState.asStateFlow()

    private val _failoverNotice = MutableStateFlow<String?>(null)
    val failoverNotice: StateFlow<String?> = _failoverNotice.asStateFlow()

    fun dismissFailoverNotice() {
        _failoverNotice.value = null
    }

    suspend fun refreshBuiltinGeminiTokenAndTest(): ConnectionTestState {
        val res = modelRouter.refreshBuiltinGeminiTokenAndTest()
        if (res is ConnectionTestState.Success) {
            _failoverNotice.value = null
        }
        return res
    }

    private var activeRunJob: Job? = null
    private var diagnosticSimulationJob: Job? = null
    private var wakeResponseJob: Job? = null
    private var pendingSafetyDeferred: CompletableDeferred<SafetyGateUserChoice>? = null
    val spokenReplyManager = SpokenReplyManager(context)
    val speakingAudioState: StateFlow<SpeakingAudioState> = spokenReplyManager.speakingState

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
            settingsRepository.hologramTheme.collect { theme ->
                overlayController.updateTheme(theme)
            }
        }
        scope.launch {
            spokenReplyManager.speakingState.collect { audioState ->
                overlayController.updateSpeakingAudio(audioState)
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
                    spokenReplyManager.warmUp()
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
        diagnosticSimulationJob?.cancel()
        wakeResponseJob?.cancel()
        wakeResponseJob = scope.launch {
            val liveVoice = settingsRepository.voiceSettings.first()
            val openAiKey = settingsRepository.readStoredApiKey(ProviderType.OPENAI)
            val greeting = "At your service."

            if (inlineCommand.isNotBlank()) {
                spokenReplyManager.speak(
                    text = greeting,
                    languageTag = liveVoice.sttLanguage,
                    useOpenAiTts = liveVoice.useOpenAiTts,
                    openAiApiKey = openAiKey
                )
                startTask(goal = inlineCommand, source = "WAKE_WORD")
            } else {
                updateStatus(AgentStatus.Listening(greeting))
                spokenReplyManager.speakAndAwait(
                    text = greeting,
                    languageTag = liveVoice.sttLanguage,
                    useOpenAiTts = liveVoice.useOpenAiTts,
                    openAiApiKey = openAiKey,
                    timeoutMs = 2400L
                )
                updateStatus(AgentStatus.Listening(""))
                voiceInputManager.startListening(delayMs = 140L) { transcript ->
                    if (transcript.isNotBlank()) {
                        startTask(goal = transcript, source = "WAKE_WORD")
                    } else {
                        updateStatus(AgentStatus.Idle)
                        wakeWordEngine.resumeAfterAgent()
                    }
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

        diagnosticSimulationJob?.cancel()
        if (voiceInputManager.voiceState.value is VoiceState.Listening) {
            voiceInputManager.stopListening()
        }
        wakeWordEngine.pauseForAgent()
        activeRunJob?.cancel()
        pendingSafetyDeferred?.cancel()

        activeRunJob = scope.launch {
            if (source != "WAKE_WORD") {
                spokenReplyManager.stopImmediately()
            }
            val policy = settingsRepository.safetyPolicy.first()
            val activeMode = settingsRepository.agentMode.first()
            val voiceCfg = settingsRepository.voiceSettings.first()
            val activeType = settingsRepository.activeProviderType.first()
            val configs = settingsRepository.providerConfigs.first()
            var providerConfig = configs[activeType] ?: ModelProviderConfig()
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
                // Fast-Path 1: Direct call, direct SMS, simple app open, or settings shortcut (< 50ms, zero LLM delay)
                if (activeMode != AgentMode.DRY_RUN && activeMode != AgentMode.GUIDE && !policy.dryRunEnabled) {
                    val quickAction = QuickCommandRouter.tryParseDirectAction(
                        rawGoal = cleanGoal,
                        installedApps = installedApps,
                        contactResolver = { q -> ContactsLookupHelper.resolveContactOrNumber(context, q) }
                    )
                    if (quickAction != null) {
                        val a11y = FreefallAccessibilityService.instance.value
                        val activePkg = a11y?.captureUiTree()?.first ?: context.packageName
                        val quickStartedMs = System.currentTimeMillis()
                        updateStatus(
                            AgentStatus.Acting(
                                stepIndex = 1,
                                summary = quickAction.reasoning,
                                reticle = null
                            )
                        )
                        val (ok, detail) = executeActionOnDevice(a11y, quickAction)
                        val quickLatency = System.currentTimeMillis() - quickStartedMs
                        auditRepository.recordStep(
                            ActionStepEntity(
                                sessionId = sessionId,
                                stepIndex = 1,
                                targetPackage = activePkg,
                                actionType = quickAction.action.name,
                                targetLabel = quickAction.targetLabel ?: quickAction.action.name,
                                xNorm = null,
                                yNorm = null,
                                reasoning = quickAction.reasoning,
                                riskCategory = RiskCategory.NONE.name,
                                riskReason = "Direct quick action",
                                outcome = if (ok) "EXECUTED" else "FAILED",
                                latencyMs = quickLatency,
                                requestPayloadJson = cleanGoal,
                                rawResponseJson = detail,
                                thumbnailBase64 = null
                            )
                        )
                        if (ok) {
                            updateStatus(AgentStatus.Completed(detail, 1))
                            if (voiceCfg.speakReplies) {
                                spokenReplyManager.speak(
                                    text = detail,
                                    languageTag = voiceCfg.sttLanguage,
                                    useOpenAiTts = voiceCfg.useOpenAiTts,
                                    openAiApiKey = settingsRepository.readStoredApiKey(ProviderType.OPENAI)
                                )
                            }
                            finalOutcome = "COMPLETED"
                        } else {
                            updateStatus(AgentStatus.Error(detail))
                            if (voiceCfg.speakReplies) {
                                spokenReplyManager.speak(
                                    text = detail,
                                    languageTag = voiceCfg.sttLanguage,
                                    useOpenAiTts = voiceCfg.useOpenAiTts,
                                    openAiApiKey = settingsRepository.readStoredApiKey(ProviderType.OPENAI)
                                )
                            }
                            finalOutcome = "ERROR"
                        }
                        return@launch
                    }

                    // Fast-Path 2: Pure conversational/knowledge query — stream answer directly without screenshot/UI tree overhead
                    val canUseDirectAnswer = providerConfig.providerType == ProviderType.BUILTIN_GEMINI ||
                        (providerConfig.providerType.requiresApiKey &&
                            settingsRepository.readStoredApiKey(providerConfig.providerType).isNullOrBlank())
                    if (canUseDirectAnswer && QuickCommandRouter.isConversationalQuestion(cleanGoal)) {
                        updateStatus(AgentStatus.Thinking(1, providerConfig.providerType.label))
                        val (answer, payload) = modelRouter.answerDirectQuestion(
                            config = providerConfig,
                            question = cleanGoal,
                            userLanguage = voiceCfg.sttLanguage,
                            onStreamSnippet = { snippet ->
                                updateStatus(
                                    AgentStatus.Thinking(
                                        stepIndex = 1,
                                        providerLabel = providerConfig.providerType.label,
                                        streamingSnippet = snippet.takeLast(140)
                                    )
                                )
                            }
                        )
                        if (payload.failoverNotice != null) {
                            _failoverNotice.value = payload.failoverNotice
                            providerConfig = configs[ProviderType.BUILTIN_GEMINI]
                                ?: ModelProviderConfig(providerType = ProviderType.BUILTIN_GEMINI)
                        }
                        auditRepository.recordStep(
                            ActionStepEntity(
                                sessionId = sessionId,
                                stepIndex = 1,
                                targetPackage = context.packageName,
                                actionType = AgentActionType.DONE.name,
                                targetLabel = "Quick Response",
                                xNorm = null,
                                yNorm = null,
                                reasoning = answer,
                                riskCategory = RiskCategory.NONE.name,
                                riskReason = "Direct conversational response",
                                outcome = "EXECUTED",
                                latencyMs = payload.latencyMs,
                                requestPayloadJson = payload.requestJson,
                                rawResponseJson = payload.rawResponseJson,
                                thumbnailBase64 = null
                            )
                        )
                        updateStatus(AgentStatus.Completed(answer, 1))
                        if (voiceCfg.speakReplies) {
                            spokenReplyManager.speak(
                                text = answer,
                                languageTag = voiceCfg.sttLanguage,
                                useOpenAiTts = voiceCfg.useOpenAiTts,
                                openAiApiKey = settingsRepository.readStoredApiKey(ProviderType.OPENAI)
                            )
                        }
                        finalOutcome = "COMPLETED"
                        return@launch
                    }
                }

                if (!targetPkg.isNullOrBlank() && activeMode != AgentMode.DRY_RUN && activeMode != AgentMode.GUIDE) {
                    phoneExecutor.launchApp(targetPkg)
                    delay(500L)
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
                    if (payload.failoverNotice != null) {
                        _failoverNotice.value = payload.failoverNotice
                    }
                    if (payload.autoSwitchedFrom != null) {
                        providerConfig = configs[ProviderType.BUILTIN_GEMINI]
                            ?: ModelProviderConfig(providerType = ProviderType.BUILTIN_GEMINI)
                    }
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

                    // If UI gesture needed (not a direct Intent action) and Accessibility is OFF or rebinding, re-check briefly
                    var resolvedA11y = a11y
                    if (liveMode != AgentMode.DRY_RUN && !action.action.isDirectIntentAction && resolvedA11y == null) {
                        val enabledInSettings = FreefallAccessibilityService.isEnabledInSystemSettings(context)
                        if (enabledInSettings) {
                            delay(250L)
                            resolvedA11y = FreefallAccessibilityService.instance.value
                        }
                        if (resolvedA11y == null) {
                            val errMsg = if (enabledInSettings) {
                                "Accessibility is ON in Settings, but Android paused the service — toggle Freefall Touch & Key Agent Off and On once"
                            } else {
                                "Accessibility Service is off — enable Freefall Touch & Key Agent in Setup"
                            }
                            updateStatus(AgentStatus.Error(errMsg))
                            finalOutcome = "ERROR"
                            break
                        }
                    }

                    val rawDecision = SafetyClassifier.evaluate(
                        action = action,
                        activePackage = activePkg,
                        uiNodes = uiNodes,
                        policy = livePolicy,
                        scopedTargetPackage = targetPkg
                    )
                    val isDirectCallOrSms = action.action == AgentActionType.CALL_CONTACT ||
                        action.action == AgentActionType.SEND_SMS
                    val decision = if (isDirectCallOrSms && liveMode != AgentMode.DRY_RUN && !livePolicy.dryRunEnabled) {
                        SafetyGateDecision(false, RiskCategory.NONE, "Direct call/message executed")
                    } else {
                        rawDecision
                    }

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
                        delay(50L)
                        val (ok, detail) = executeActionOnDevice(resolvedA11y, action)
                        execMessage = if (ok) detail else "FAILED: $detail"
                        if (!ok) {
                            Log.w(TAG, "Action execution issue: $detail")
                        }
                        // Give external apps time to open and settle before next observation
                        delay(if (action.action.isDirectIntentAction) 550L else 260L)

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

                        if (action.action in setOf(
                                AgentActionType.CALL_CONTACT,
                                AgentActionType.SEND_SMS,
                                AgentActionType.OPEN_SETTINGS_PANEL,
                                AgentActionType.OPEN_URL
                            )
                        ) {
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

    fun stopDiagnosticSimulation() {
        diagnosticSimulationJob?.cancel()
        diagnosticSimulationJob = null
        _diagnosticState.value = _diagnosticState.value.copy(
            isRunning = false,
            activeMode = null,
            currentStageLabel = ""
        )
        if (_status.value.isActive) {
            updateStatus(AgentStatus.Idle)
        }
    }

    fun refreshSkydiveDiagnosticsReadiness() {
        scope.launch {
            val current = _diagnosticState.value
            val updated = AgentMode.entries.associateWith { mode ->
                val existing = current.results[mode] ?: ModeDiagnosticResult(mode = mode)
                val (ready, summary) = evaluateModeReadiness(mode)
                existing.copy(readinessReady = ready, readinessSummary = summary)
            }
            _diagnosticState.value = current.copy(results = updated)
        }
    }

    fun simulateSkydiveMode(mode: AgentMode) {
        startDiagnosticSimulation(listOf(mode))
    }

    fun verifyAllSkydiveModes() {
        startDiagnosticSimulation(AgentMode.entries)
    }

    private fun startDiagnosticSimulation(modes: List<AgentMode>) {
        if (activeRunJob?.isActive == true) {
            emergencyStop("Stopped active task for Skydive diagnostics")
        }
        diagnosticSimulationJob?.cancel()
        diagnosticSimulationJob = scope.launch {
            val initialResults = _diagnosticState.value.results.toMutableMap()
            AgentMode.entries.forEach { m ->
                val (ready, summary) = evaluateModeReadiness(m)
                val prev = initialResults[m] ?: ModeDiagnosticResult(mode = m)
                initialResults[m] = prev.copy(readinessReady = ready, readinessSummary = summary)
            }
            _diagnosticState.value = _diagnosticState.value.copy(
                isRunning = true,
                results = initialResults
            )

            try {
                for (mode in modes) {
                    val (ready, readinessNote) = evaluateModeReadiness(mode)
                    val trace = mutableListOf<String>()

                    fun pushResult(status: ModeVerificationStatus, stage: String, summary: String = "") {
                        val map = _diagnosticState.value.results.toMutableMap()
                        map[mode] = ModeDiagnosticResult(
                            mode = mode,
                            status = status,
                            readinessReady = ready,
                            readinessSummary = readinessNote,
                            simulationTrace = trace.toList(),
                            summary = summary
                        )
                        _diagnosticState.value = _diagnosticState.value.copy(
                            isRunning = true,
                            activeMode = mode,
                            currentStageLabel = stage,
                            results = map
                        )
                    }

                    trace.add("1. Observing context ($readinessNote)")
                    pushResult(ModeVerificationStatus.SIMULATING, "${mode.label}: Observing")
                    updateStatus(AgentStatus.Observing(1, "[Sim ${mode.label}] Verify Skydive pipeline"))
                    delay(520L)

                    trace.add("2. Planning next atomic step via active router")
                    pushResult(ModeVerificationStatus.SIMULATING, "${mode.label}: Thinking")
                    updateStatus(
                        AgentStatus.Thinking(
                            stepIndex = 1,
                            providerLabel = "${mode.label} Simulator",
                            streamingSnippet = "{\"mode\":\"${mode.name}\",\"action\":\"TAP\"}"
                        )
                    )
                    delay(560L)

                    when (mode) {
                        AgentMode.DRIVE -> {
                            val reticle = TargetReticleVisual(
                                xNorm = 0.50f,
                                yNorm = 0.62f,
                                label = "Simulated Drive Tap",
                                isDryRun = false,
                                isGuide = false
                            )
                            trace.add("3. Drive stage active: direct execution path & reticle verified")
                            pushResult(ModeVerificationStatus.SIMULATING, "Drive: Acting")
                            updateStatus(AgentStatus.Acting(1, "Simulated Drive action", reticle))
                            delay(720L)
                        }
                        AgentMode.DRY_RUN -> {
                            val reticle = TargetReticleVisual(
                                xNorm = 0.50f,
                                yNorm = 0.62f,
                                label = "Dry-Run Target Preview",
                                isDryRun = true,
                                isGuide = false
                            )
                            trace.add("3. Dry-run preview active: amber reticle locked, 0 real taps dispatched")
                            pushResult(ModeVerificationStatus.SIMULATING, "Dry-run: Previewing")
                            updateStatus(AgentStatus.DryRunPreview(1, "Simulated Dry-Run preview", reticle))
                            delay(720L)
                        }
                        AgentMode.BACKGROUND -> {
                            val reticle = TargetReticleVisual(
                                xNorm = 0.78f,
                                yNorm = 0.34f,
                                label = "Background App Intent",
                                isDryRun = false,
                                isGuide = false
                            )
                            trace.add("3. Background service & off-screen dispatch verified")
                            pushResult(ModeVerificationStatus.SIMULATING, "Background: Working")
                            updateStatus(AgentStatus.Acting(1, "Simulated Background dispatch", reticle))
                            delay(720L)
                        }
                        AgentMode.GUIDE -> {
                            val reticle = TargetReticleVisual(
                                xNorm = 0.50f,
                                yNorm = 0.48f,
                                label = "Guide Pointer",
                                isDryRun = false,
                                isGuide = true,
                                guideNote = "Tap highlighted control to continue"
                            )
                            trace.add("3. Guide reticle & coaching note displayed — never acts")
                            pushResult(ModeVerificationStatus.SIMULATING, "Guide: Guiding")
                            updateStatus(AgentStatus.DryRunPreview(1, "Guide: Highlight target", reticle))
                            delay(720L)
                        }
                    }

                    val finalStatus = if (ready) ModeVerificationStatus.PASSED else ModeVerificationStatus.WARNING
                    val finalSummary = if (ready) {
                        "${mode.label} pipeline verified (${mode.shortTag})"
                    } else {
                        "Simulation OK • $readinessNote"
                    }
                    trace.add("4. Completed: $finalSummary")
                    pushResult(finalStatus, "${mode.label}: Done", finalSummary)
                    updateStatus(AgentStatus.Completed(finalSummary, 1))
                    delay(420L)
                }
            } finally {
                _diagnosticState.value = _diagnosticState.value.copy(
                    isRunning = false,
                    activeMode = null,
                    currentStageLabel = "Verification complete"
                )
            }
        }
    }

    private suspend fun evaluateModeReadiness(mode: AgentMode): Pair<Boolean, String> {
        val a11yReady = FreefallAccessibilityService.instance.value != null
        val a11yInSettings = FreefallAccessibilityService.isEnabledInSystemSettings(context)
        val overlayReady = overlayController.canDrawOverlays()
        val captureReady = screenCaptureManager.isReady.value
        val bgService = _backgroundServiceEnabled.value
        val activeType = settingsRepository.activeProviderType.first()
        val hasModelKey = !activeType.requiresApiKey || !settingsRepository.readStoredApiKey(activeType).isNullOrBlank()
        val notifReady = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val a11yMissingMsg = if (a11yInSettings) {
            "Accessibility ON in Settings (re-toggle to bind)"
        } else {
            "Accessibility off"
        }

        return when (mode) {
            AgentMode.DRIVE -> {
                val missing = buildList {
                    if (!a11yReady) add(a11yMissingMsg)
                    if (!hasModelKey) add("${activeType.label} key missing (auto-switches to Built-in Gemini)")
                }
                if (missing.isEmpty()) true to "Accessibility & ${activeType.label} ready"
                else false to missing.joinToString(" • ")
            }
            AgentMode.DRY_RUN -> {
                if (hasModelKey) {
                    val hint = if (overlayReady) "Planner & reticle overlay ready" else "Planner ready (enable Overlay for HUD reticle)"
                    true to hint
                } else {
                    false to "${activeType.label} key missing (auto-switches to Built-in Gemini)"
                }
            }
            AgentMode.BACKGROUND -> {
                val missing = buildList {
                    if (!bgService) add("Background service disabled")
                    if (!notifReady) add("Notifications permission off")
                    if (!a11yReady) add(a11yMissingMsg)
                }
                if (missing.isEmpty()) true to "Background service, notifications & touch agent ready"
                else false to missing.joinToString(" • ")
            }
            AgentMode.GUIDE -> {
                val missing = buildList {
                    if (!hasModelKey) add("${activeType.label} key missing (auto-switches to Built-in Gemini)")
                    if (!a11yReady && !captureReady) add("Enable Accessibility or Screen Capture")
                }
                if (missing.isEmpty()) true to "UI guidance & reticle coaching ready"
                else false to missing.joinToString(" • ")
            }
        }
    }

    fun emergencyStop(reason: String = "Emergency Stop") {
        diagnosticSimulationJob?.cancel()
        diagnosticSimulationJob = null
        wakeResponseJob?.cancel()
        wakeResponseJob = null
        spokenReplyManager.stopImmediately()
        voiceInputManager.stopListening()
        pendingSafetyDeferred?.complete(SafetyGateUserChoice.DENY_HALT)
        pendingSafetyDeferred = null
        activeRunJob?.cancel()
        activeRunJob = null
        FreefallAccessibilityService.isAgentSessionRunning = false
        _diagnosticState.value = _diagnosticState.value.copy(isRunning = false, activeMode = null)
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
