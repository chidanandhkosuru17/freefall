package com.example.ui

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.agent.FreefallAccessibilityService
import com.example.agent.FreefallAgentService
import com.example.agent.FreefallRuntime
import com.example.agent.VoiceState
import com.example.ai.clearManualAppCheckDebugToken
import com.example.ai.getAppCheckProviderLabel
import com.example.ai.hasManualAppCheckDebugToken
import com.example.ai.saveManualAppCheckDebugToken
import com.example.data.local.ActionStepEntity
import com.example.data.local.ExecutionSessionEntity
import com.example.model.AgentMode
import com.example.model.AgentStatus
import com.example.model.ConnectionTestState
import com.example.model.DoctorReport
import com.example.model.HologramTheme
import com.example.model.InstalledAppInfo
import com.example.model.McpServerState
import com.example.model.ModelProviderConfig
import com.example.model.PermissionReadiness
import com.example.model.ProviderType
import com.example.model.SafetyGateUserChoice
import com.example.model.SafetyPolicyConfig
import com.example.model.SkydiveDiagnosticState
import com.example.model.VoiceSettingsConfig
import com.example.model.WakeWordConfig
import com.example.model.WakeWordState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val ctx = application.applicationContext
    private val settingsRepo = FreefallRuntime.settingsRepository(ctx)
    private val auditRepo = FreefallRuntime.auditRepository(ctx)
    private val screenMgr = FreefallRuntime.screenCaptureManager(ctx)
    private val voiceMgr = FreefallRuntime.voiceInputManager(ctx)
    private val orchestrator = FreefallRuntime.orchestrator(ctx)

    val agentStatus: StateFlow<AgentStatus> = orchestrator.status
    val voiceState: StateFlow<VoiceState> = voiceMgr.voiceState
    val wakeWordState: StateFlow<WakeWordState> = orchestrator.wakeWordEngine.state
    val overlayVisible: StateFlow<Boolean> = orchestrator.overlayVisible
    val backgroundServiceEnabled: StateFlow<Boolean> = settingsRepo.backgroundServiceEnabled
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)
    val mcpState: StateFlow<McpServerState> = orchestrator.mcpServer.state

    val safetyPolicy: StateFlow<SafetyPolicyConfig> = settingsRepo.safetyPolicy
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SafetyPolicyConfig())

    val agentMode: StateFlow<AgentMode> = settingsRepo.agentMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AgentMode.DRIVE)

    val hologramTheme: StateFlow<HologramTheme> = settingsRepo.hologramTheme
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HologramTheme.HOLOGRAM_BLUE)

    val diagnosticState: StateFlow<SkydiveDiagnosticState> = orchestrator.diagnosticState
    val failoverNotice: StateFlow<String?> = orchestrator.failoverNotice

    val voiceSettings: StateFlow<VoiceSettingsConfig> = settingsRepo.voiceSettings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), VoiceSettingsConfig())

    val wakeWordConfig: StateFlow<WakeWordConfig> = settingsRepo.wakeWordConfig
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), WakeWordConfig())

    val activeProviderType: StateFlow<ProviderType> = settingsRepo.activeProviderType
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ProviderType.BUILTIN_GEMINI)

    val providerConfigs: StateFlow<Map<ProviderType, ModelProviderConfig>> = settingsRepo.providerConfigs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    val targetAppPackage: StateFlow<String?> = settingsRepo.targetAppPackage
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val mcpConfig: StateFlow<Triple<Int, Boolean, String>> = settingsRepo.mcpConfig
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), Triple(7842, false, ""))

    val sessions: StateFlow<List<ExecutionSessionEntity>> = auditRepo.sessions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentSteps: StateFlow<List<ActionStepEntity>> = auditRepo.recentSteps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _commandInput = MutableStateFlow("")
    val commandInput: StateFlow<String> = _commandInput.asStateFlow()

    private val _installedApps = MutableStateFlow<List<InstalledAppInfo>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppInfo>> = _installedApps.asStateFlow()

    private val _connectionTests = MutableStateFlow<Map<ProviderType, ConnectionTestState>>(emptyMap())
    val connectionTests: StateFlow<Map<ProviderType, ConnectionTestState>> = _connectionTests.asStateFlow()

    private val _doctorReport = MutableStateFlow<DoctorReport?>(null)
    val doctorReport: StateFlow<DoctorReport?> = _doctorReport.asStateFlow()

    private val _doctorRunning = MutableStateFlow(false)
    val doctorRunning: StateFlow<Boolean> = _doctorRunning.asStateFlow()

    private val _appCheckProviderLabel = MutableStateFlow(getAppCheckProviderLabel(ctx))
    val appCheckProviderLabel: StateFlow<String> = _appCheckProviderLabel.asStateFlow()

    private val _hasManualDebugToken = MutableStateFlow(hasManualAppCheckDebugToken(ctx))
    val hasManualDebugToken: StateFlow<Boolean> = _hasManualDebugToken.asStateFlow()

    private val accessibilityMgr = ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
    private val accessibilityStateListener = AccessibilityManager.AccessibilityStateChangeListener {
        _permissionPulse.value = _permissionPulse.value + 1
    }

    private val _permissionPulse = MutableStateFlow(0)
    val permissionReadiness: StateFlow<PermissionReadiness> = combine(
        FreefallAccessibilityService.instance,
        screenMgr.isReady,
        _permissionPulse
    ) { a11y, captureReady, _ ->
        val a11yInSettings = FreefallAccessibilityService.isEnabledInSystemSettings(ctx)
        val micOk = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val callOk = ContextCompat.checkSelfPermission(ctx, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
        val smsOk = ContextCompat.checkSelfPermission(ctx, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED
        val contactsOk = ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        val notifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        PermissionReadiness(
            accessibilityEnabled = a11y != null,
            accessibilityEnabledInSettings = a11yInSettings,
            overlayEnabled = Settings.canDrawOverlays(ctx),
            screenCaptureReady = captureReady,
            micPermissionGranted = micOk,
            callPhoneGranted = callOk,
            smsPermissionGranted = smsOk,
            contactsGranted = contactsOk,
            notificationPermissionGranted = notifOk
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PermissionReadiness())

    init {
        accessibilityMgr?.addAccessibilityStateChangeListener(accessibilityStateListener)
        loadInstalledApps()
        orchestrator.syncBackgroundAndOverlayOnResume()
        viewModelScope.launch {
            settingsRepo.ensureMcpToken()
        }
    }

    override fun onCleared() {
        accessibilityMgr?.removeAccessibilityStateChangeListener(accessibilityStateListener)
        super.onCleared()
    }

    fun refreshPermissions() {
        _permissionPulse.value = _permissionPulse.value + 1
        orchestrator.syncBackgroundAndOverlayOnResume()
    }

    fun onCommandInputChange(value: String) {
        _commandInput.value = value
    }

    fun runCommand(goal: String = _commandInput.value, source: String = "TEXT") {
        val trimmed = goal.trim()
        if (trimmed.isEmpty()) return
        if (source == "TEXT") {
            _commandInput.value = ""
        } else {
            _commandInput.value = trimmed
        }
        orchestrator.startTask(trimmed, source)
    }

    fun runOfflineDemo() {
        orchestrator.startOfflineDemo()
    }

    fun toggleVoiceInput() {
        orchestrator.toggleVoiceCommandFromOverlay { transcript ->
            _commandInput.value = transcript
        }
    }

    fun startPushToTalk() {
        orchestrator.startPushToTalk { transcript ->
            _commandInput.value = transcript
        }
    }

    fun releasePushToTalk() {
        orchestrator.releasePushToTalk()
    }

    fun runDoctorDiagnostics(testLiveModel: Boolean = true) {
        viewModelScope.launch {
            _doctorRunning.value = true
            val report = orchestrator.runDoctorDiagnostics(testLiveModel)
            _doctorReport.value = report
            _doctorRunning.value = false
        }
    }

    fun emergencyStop(reason: String = "Console Emergency Stop") {
        orchestrator.emergencyStop(reason)
    }

    fun resolveSafetyGate(choice: SafetyGateUserChoice) {
        orchestrator.resolveSafetyGate(choice)
    }

    fun setOverlayEnabled(enabled: Boolean) {
        orchestrator.setOverlayEnabled(enabled)
    }

    fun setBackgroundServiceEnabled(enabled: Boolean) {
        orchestrator.setBackgroundServiceEnabled(enabled)
    }

    fun attachMediaProjectionToken(resultCode: Int, data: Intent) {
        val intent = Intent(ctx, FreefallAgentService::class.java).apply {
            action = FreefallAgentService.ACTION_ATTACH_MEDIA_PROJECTION
            putExtra(FreefallAgentService.EXTRA_RESULT_CODE, resultCode)
            putExtra(FreefallAgentService.EXTRA_RESULT_DATA, data)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.startForegroundService(intent)
        } else {
            ctx.startService(intent)
        }
    }

    fun setDryRun(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setDryRun(enabled) }
    }

    fun setAgentMode(mode: AgentMode) {
        viewModelScope.launch { settingsRepo.setAgentMode(mode) }
    }

    fun setHologramTheme(theme: HologramTheme) {
        viewModelScope.launch { settingsRepo.setHologramTheme(theme) }
    }

    fun refreshSkydiveDiagnostics() {
        orchestrator.refreshSkydiveDiagnosticsReadiness()
    }

    fun simulateSkydiveMode(mode: AgentMode) {
        orchestrator.simulateSkydiveMode(mode)
    }

    fun verifyAllSkydiveModes() {
        orchestrator.verifyAllSkydiveModes()
    }

    fun stopDiagnosticSimulation() {
        orchestrator.stopDiagnosticSimulation()
    }

    fun setSpeakReplies(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepo.setSpeakReplies(enabled)
            if (!enabled) orchestrator.spokenReplyManager.stopImmediately()
        }
    }

    fun setUseOpenAiTts(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setUseOpenAiTts(enabled) }
    }

    fun setSttLanguage(languageTag: String) {
        viewModelScope.launch { settingsRepo.setSttLanguage(languageTag) }
    }

    fun setWhisperLocalEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setWhisperLocalEnabled(enabled) }
    }

    fun setWhisperLocalUrl(url: String) {
        viewModelScope.launch { settingsRepo.setWhisperLocalUrl(url) }
    }

    fun toggleExcludedCapturePackage(pkg: String) {
        viewModelScope.launch { settingsRepo.toggleExcludedCapturePackage(pkg) }
    }

    fun setConfirmSend(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setConfirmSend(enabled) }
    }

    fun setConfirmDelete(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setConfirmDelete(enabled) }
    }

    fun setConfirmPurchase(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setConfirmPurchase(enabled) }
    }

    fun setConfirmSettings(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setConfirmSettings(enabled) }
    }

    fun setScopedMode(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setScopedMode(enabled) }
    }

    fun toggleAllowedPackage(pkg: String) {
        viewModelScope.launch { settingsRepo.toggleAllowedPackage(pkg) }
    }

    fun setVolumePanic(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setVolumePanic(enabled) }
    }

    fun setObserveUiTree(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setObserveUiTree(enabled) }
    }

    fun setTargetAppPackage(pkg: String?) {
        viewModelScope.launch { settingsRepo.setTargetAppPackage(pkg) }
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        orchestrator.setWakeWordEnabled(enabled)
    }

    fun setWakePhrase(phrase: String) {
        viewModelScope.launch { settingsRepo.setWakePhrase(phrase) }
    }

    fun setWakeChimeEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.setWakeChimeEnabled(enabled) }
    }

    fun refreshWakeListenerAfterPermission() {
        orchestrator.refreshWakeListenerAfterPermission()
    }

    fun setActiveProvider(providerType: ProviderType) {
        viewModelScope.launch {
            settingsRepo.setActiveProvider(providerType)
            orchestrator.dismissFailoverNotice()
        }
    }

    fun dismissFailoverNotice() {
        orchestrator.dismissFailoverNotice()
    }

    fun refreshBuiltinGeminiToken() {
        viewModelScope.launch {
            _connectionTests.value = _connectionTests.value + (ProviderType.BUILTIN_GEMINI to ConnectionTestState.Testing)
            val result = orchestrator.refreshBuiltinGeminiTokenAndTest()
            _appCheckProviderLabel.value = getAppCheckProviderLabel(ctx)
            _hasManualDebugToken.value = hasManualAppCheckDebugToken(ctx)
            _connectionTests.value = _connectionTests.value + (ProviderType.BUILTIN_GEMINI to result)
        }
    }

    fun saveManualDebugToken(token: String) {
        viewModelScope.launch {
            if (!saveManualAppCheckDebugToken(ctx, token)) return@launch
            _appCheckProviderLabel.value = getAppCheckProviderLabel(ctx)
            _hasManualDebugToken.value = hasManualAppCheckDebugToken(ctx)
            _connectionTests.value = _connectionTests.value + (ProviderType.BUILTIN_GEMINI to ConnectionTestState.Testing)
            val result = orchestrator.refreshBuiltinGeminiTokenAndTest()
            _connectionTests.value = _connectionTests.value + (ProviderType.BUILTIN_GEMINI to result)
        }
    }

    fun clearManualDebugToken() {
        viewModelScope.launch {
            clearManualAppCheckDebugToken(ctx)
            _appCheckProviderLabel.value = getAppCheckProviderLabel(ctx)
            _hasManualDebugToken.value = hasManualAppCheckDebugToken(ctx)
            _connectionTests.value = _connectionTests.value + (ProviderType.BUILTIN_GEMINI to ConnectionTestState.Testing)
            val result = orchestrator.refreshBuiltinGeminiTokenAndTest()
            _connectionTests.value = _connectionTests.value + (ProviderType.BUILTIN_GEMINI to result)
        }
    }

    fun saveProviderProfile(
        providerType: ProviderType,
        modelId: String,
        baseUrl: String,
        visionEnabled: Boolean,
        newApiKey: String?
    ) {
        viewModelScope.launch {
            settingsRepo.updateProviderProfile(providerType, modelId, baseUrl, visionEnabled, newApiKey)
            orchestrator.dismissFailoverNotice()
        }
    }

    fun clearProviderKey(providerType: ProviderType) {
        viewModelScope.launch { settingsRepo.clearProviderKey(providerType) }
    }

    fun testProviderConnection(providerType: ProviderType) {
        viewModelScope.launch {
            _connectionTests.value = _connectionTests.value + (providerType to ConnectionTestState.Testing)
            val cfg = settingsRepo.providerConfigs.first()[providerType]
                ?: ModelProviderConfig(providerType = providerType)
            var result = orchestrator.modelRouter.testConnection(cfg)
            if (result is ConnectionTestState.Failure &&
                providerType != ProviderType.BUILTIN_GEMINI &&
                com.example.ai.ModelRouter.shouldAutoSwitchToBuiltinGemini(providerType, IllegalStateException(result.error))
            ) {
                settingsRepo.setActiveProvider(ProviderType.BUILTIN_GEMINI)
                result = ConnectionTestState.Failure(
                    "${result.error} Auto-switched to keyless Built-in Gemini."
                )
            }
            _connectionTests.value = _connectionTests.value + (providerType to result)
        }
    }

    fun toggleMcpServer(enable: Boolean) {
        viewModelScope.launch {
            if (enable) {
                val token = settingsRepo.ensureMcpToken()
                val (port, allowLan, _) = settingsRepo.mcpConfig.first()
                orchestrator.mcpServer.start(port, allowLan, token)
            } else {
                orchestrator.mcpServer.stop()
            }
        }
    }

    fun updateMcpSettings(port: Int, allowLan: Boolean) {
        viewModelScope.launch {
            settingsRepo.updateMcpSettings(port, allowLan)
            if (mcpState.value.isRunning) {
                val token = settingsRepo.ensureMcpToken()
                orchestrator.mcpServer.start(port, allowLan, token)
            }
        }
    }

    fun regenerateMcpToken() {
        viewModelScope.launch {
            val token = settingsRepo.regenerateMcpToken()
            if (mcpState.value.isRunning) {
                val (port, allowLan, _) = settingsRepo.mcpConfig.first()
                orchestrator.mcpServer.start(port, allowLan, token)
            }
        }
    }

    fun purgeAuditLogs() {
        viewModelScope.launch { auditRepo.purgeAllLogs() }
    }

    private fun loadInstalledApps() {
        viewModelScope.launch {
            val apps = withContext(Dispatchers.IO) {
                orchestrator.phoneExecutor.loadLaunchableApps()
            }
            _installedApps.value = apps
        }
    }
}
