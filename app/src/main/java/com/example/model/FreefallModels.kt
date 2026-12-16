package com.example.model

enum class ProviderType(
    val label: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val requiresApiKey: Boolean,
    val supportsLocalEndpoint: Boolean
) {
    BUILTIN_GEMINI(
        label = "Built-in Gemini",
        defaultBaseUrl = "firebase-ai-logic",
        defaultModel = "gemini-4-hydrogen",
        requiresApiKey = false,
        supportsLocalEndpoint = false
    ),
    OPENAI(
        label = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-4o-mini",
        requiresApiKey = true,
        supportsLocalEndpoint = false
    ),
    ANTHROPIC(
        label = "Anthropic Claude",
        defaultBaseUrl = "https://api.anthropic.com/v1",
        defaultModel = "claude-3-5-sonnet-latest",
        requiresApiKey = true,
        supportsLocalEndpoint = false
    ),
    OPENROUTER(
        label = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultModel = "google/gemini-2.5-flash",
        requiresApiKey = true,
        supportsLocalEndpoint = false
    ),
    CUSTOM_GEMINI(
        label = "Custom Gemini Key",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
        defaultModel = "gemini-4-hydrogen",
        requiresApiKey = true,
        supportsLocalEndpoint = false
    ),
    OLLAMA_LOCAL(
        label = "Ollama / LM Studio / vLLM",
        defaultBaseUrl = "http://10.0.2.2:11434/v1",
        defaultModel = "qwen2.5vl:7b",
        requiresApiKey = false,
        supportsLocalEndpoint = true
    )
}

data class ModelProviderConfig(
    val providerType: ProviderType = ProviderType.BUILTIN_GEMINI,
    val modelId: String = ProviderType.BUILTIN_GEMINI.defaultModel,
    val baseUrl: String = ProviderType.BUILTIN_GEMINI.defaultBaseUrl,
    val visionEnabled: Boolean = true,
    val hasStoredKey: Boolean = false
)

enum class AgentActionType {
    TAP,
    DOUBLE_TAP,
    LONG_PRESS,
    TYPE,
    TYPE_AND_SUBMIT,
    SCROLL,
    BACK,
    HOME,
    RECENTS,
    NOTIFICATIONS,
    QUICK_SETTINGS,
    LAUNCH_APP,
    CALL_CONTACT,
    OPEN_WHATSAPP,
    SEND_SMS,
    SEND_SMS_DRAFT,
    SEND_EMAIL,
    OPEN_SETTINGS_PANEL,
    OPEN_URL,
    WAIT,
    DONE,
    FAIL;

    val isDirectIntentAction: Boolean
        get() = this in setOf(
            LAUNCH_APP,
            CALL_CONTACT,
            OPEN_WHATSAPP,
            SEND_SMS,
            SEND_SMS_DRAFT,
            SEND_EMAIL,
            OPEN_SETTINGS_PANEL,
            OPEN_URL
        )

    companion object {
        fun fromWire(raw: String): AgentActionType {
            return entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: WAIT
        }
    }
}

data class AgentAction(
    val action: AgentActionType,
    val xNorm: Float? = null,
    val yNorm: Float? = null,
    val endXNorm: Float? = null,
    val endYNorm: Float? = null,
    val text: String? = null,
    val targetPackage: String? = null,
    val targetLabel: String? = null,
    val recipient: String? = null,
    val subject: String? = null,
    val body: String? = null,
    val settingsTarget: String? = null,
    val url: String? = null,
    val reasoning: String = "",
    val isSensitiveHint: Boolean = false
)

enum class RiskCategory(val label: String, val summary: String) {
    NONE("Safe", "Standard navigation or read interaction"),
    SEND_COMMUNICATION("Send / Submit", "May transmit a message, email, post, or form"),
    DELETE_DATA("Delete / Erase", "May permanently delete, archive, or uninstall content"),
    FINANCIAL_TRANSACTION("Purchase / Pay", "May authorize payment, checkout, or financial transfer"),
    SYSTEM_SETTINGS("System Settings", "Modifies device settings, permissions, or security"),
    OUT_OF_SCOPE_APP("Outside App Scope", "Targets an application not in your allowed scope")
}

data class SafetyGateDecision(
    val requiresConfirmation: Boolean,
    val category: RiskCategory,
    val reason: String
)

enum class SafetyGateUserChoice {
    APPROVE_ONCE,
    DENY_HALT,
    SWITCH_DRY_RUN
}

data class SafetyGateRequest(
    val stepIndex: Int,
    val action: AgentAction,
    val decision: SafetyGateDecision,
    val targetPackage: String
)

enum class AgentMode(
    val label: String,
    val shortTag: String,
    val description: String
) {
    DRIVE(
        label = "Drive",
        shortTag = "DRIVE",
        description = "Acts directly across apps and dispatches messages"
    ),
    DRY_RUN(
        label = "Dry-run",
        shortTag = "DRY",
        description = "Previews targets and plans without executing taps"
    ),
    BACKGROUND(
        label = "Background",
        shortTag = "BG",
        description = "Works inside external apps while your screen stays put"
    ),
    GUIDE(
        label = "Guide",
        shortTag = "GUIDE",
        description = "Explains, points and draws reticles — never acts"
    )
}

enum class HudStage {
    IDLE,
    LISTENING,
    THINKING,
    WORKING,
    PAUSED,
    ERROR,
    DONE
}

data class VoiceSettingsConfig(
    val speakReplies: Boolean = true,
    val useOpenAiTts: Boolean = false,
    val sttLanguage: String = "en-US",
    val whisperLocalEnabled: Boolean = false,
    val whisperLocalUrl: String = "http://127.0.0.1:8080/v1/audio/transcriptions"
)

data class SafetyPolicyConfig(
    val dryRunEnabled: Boolean = false,
    val requireConfirmSend: Boolean = false,
    val requireConfirmDelete: Boolean = true,
    val requireConfirmPurchase: Boolean = true,
    val requireConfirmSettings: Boolean = false,
    val scopedModeEnabled: Boolean = false,
    val allowedPackages: Set<String> = emptySet(),
    val excludedCapturePackages: Set<String> = emptySet(),
    val volumePanicEnabled: Boolean = true,
    val observeUiTree: Boolean = true
)

data class PermissionReadiness(
    val accessibilityEnabled: Boolean = false,
    val accessibilityEnabledInSettings: Boolean = false,
    val overlayEnabled: Boolean = false,
    val screenCaptureReady: Boolean = false,
    val micPermissionGranted: Boolean = false,
    val callPhoneGranted: Boolean = false,
    val smsPermissionGranted: Boolean = false,
    val contactsGranted: Boolean = false,
    val notificationPermissionGranted: Boolean = false
)

data class InstalledAppInfo(
    val packageName: String,
    val label: String
)

data class ContactMatch(
    val name: String,
    val phoneNumber: String? = null,
    val email: String? = null
)

data class UiNodeSummary(
    val text: String,
    val contentDescription: String,
    val viewId: String,
    val className: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val centerXNorm: Float,
    val centerYNorm: Float,
    val boundsText: String
)

data class TargetReticleVisual(
    val xNorm: Float,
    val yNorm: Float,
    val endXNorm: Float? = null,
    val endYNorm: Float? = null,
    val label: String,
    val isDryRun: Boolean,
    val isGuide: Boolean = false,
    val guideNote: String? = null
)

sealed interface AgentStatus {
    data object Idle : AgentStatus
    data class Listening(val partialTranscript: String) : AgentStatus
    data class Observing(val stepIndex: Int, val goal: String) : AgentStatus
    data class Thinking(val stepIndex: Int, val providerLabel: String, val streamingSnippet: String = "") : AgentStatus
    data class AwaitingSafety(val request: SafetyGateRequest) : AgentStatus
    data class Acting(val stepIndex: Int, val summary: String, val reticle: TargetReticleVisual?) : AgentStatus
    data class DryRunPreview(val stepIndex: Int, val summary: String, val reticle: TargetReticleVisual?) : AgentStatus
    data class Completed(val summary: String, val totalSteps: Int) : AgentStatus
    data class Halted(val reason: String) : AgentStatus
    data class Error(val message: String) : AgentStatus

    val isActive: Boolean
        get() = this is Listening || this is Observing || this is Thinking ||
            this is AwaitingSafety || this is Acting || this is DryRunPreview

    fun toHudStage(): HudStage = when (this) {
        is Idle -> HudStage.IDLE
        is Listening -> HudStage.LISTENING
        is Observing, is Thinking -> HudStage.THINKING
        is Acting, is DryRunPreview -> HudStage.WORKING
        is AwaitingSafety, is Halted -> HudStage.PAUSED
        is Error -> HudStage.ERROR
        is Completed -> HudStage.DONE
    }
}

data class PayloadSnapshot(
    val requestJson: String,
    val rawResponseJson: String,
    val latencyMs: Long,
    val modelLabel: String,
    val thumbnailBase64: String?,
    val autoSwitchedFrom: ProviderType? = null,
    val failoverNotice: String? = null
)

sealed interface ConnectionTestState {
    data object Idle : ConnectionTestState
    data object Testing : ConnectionTestState
    data class Success(val message: String, val latencyMs: Long) : ConnectionTestState
    data class Failure(val error: String) : ConnectionTestState
}

data class McpServerState(
    val isRunning: Boolean = false,
    val bindHost: String = "127.0.0.1",
    val port: Int = 7842,
    val token: String = "",
    val allowLan: Boolean = false,
    val activeRequests: Int = 0,
    val recentEvents: List<String> = emptyList(),
    val lastError: String? = null
)

data class OfflineDemoStep(
    val screenContext: String,
    val targetPackage: String,
    val action: AgentAction,
    val latencyMs: Long
)

data class WakeWordConfig(
    val enabled: Boolean = false,
    val wakePhrase: String = "JARVIS",
    val chimeEnabled: Boolean = true
)

sealed interface WakeWordState {
    data object Disabled : WakeWordState
    data class Armed(val phrase: String, val lastHeardSnippet: String = "") : WakeWordState
    data class Triggered(val inlineCommand: String) : WakeWordState
    data object PausedForAgent : WakeWordState
    data class Error(val message: String) : WakeWordState
}

enum class DoctorFixTarget {
    ACCESSIBILITY,
    OVERLAY,
    SCREEN_CAPTURE,
    MIC,
    SMS,
    CONTACTS,
    CALL_PHONE,
    NOTIFICATIONS,
    MODELS,
    VOICE
}

data class DoctorCheckItem(
    val title: String,
    val detail: String,
    val passed: Boolean,
    val fixInstruction: String,
    val fixTarget: DoctorFixTarget? = null
)

data class DoctorReport(
    val checks: List<DoctorCheckItem>,
    val visibleApiKeyNames: List<String>,
    val activeModelSummary: String,
    val activeModelReachable: Boolean?,
    val modelReachabilityNote: String,
    val generatedAtMs: Long = System.currentTimeMillis()
)

enum class HologramTheme(
    val label: String,
    val subtitle: String
) {
    HOLOGRAM_BLUE(
        label = "Hologram Blue",
        subtitle = "Classic JARVIS arc-blue matrix"
    ),
    ARC_REACTOR_GOLD(
        label = "Arc Reactor Gold",
        subtitle = "Luminous Mark LXXXV amber gold"
    ),
    QUANTUM_CYAN(
        label = "Quantum Cyan",
        subtitle = "Electric quantum telemetry cyan"
    ),
    STELLAR_CRIMSON(
        label = "Stellar Crimson",
        subtitle = "High-contrast Stark crimson core"
    )
}

enum class ModeVerificationStatus {
    IDLE,
    SIMULATING,
    PASSED,
    WARNING
}

data class ModeDiagnosticResult(
    val mode: AgentMode,
    val status: ModeVerificationStatus = ModeVerificationStatus.IDLE,
    val readinessReady: Boolean = false,
    val readinessSummary: String = "",
    val simulationTrace: List<String> = emptyList(),
    val summary: String = ""
)

data class SkydiveDiagnosticState(
    val isRunning: Boolean = false,
    val activeMode: AgentMode? = null,
    val currentStageLabel: String = "",
    val results: Map<AgentMode, ModeDiagnosticResult> = AgentMode.entries.associateWith {
        ModeDiagnosticResult(mode = it)
    }
)

data class SpeakingAudioState(
    val isSpeaking: Boolean = false,
    val amplitude: Float = 0f,
    val bands: List<Float> = DEFAULT_WAVE_BANDS
) {
    companion object {
        val DEFAULT_WAVE_BANDS = listOf(0.14f, 0.22f, 0.30f, 0.24f, 0.36f, 0.24f, 0.30f, 0.22f, 0.14f)
    }
}
