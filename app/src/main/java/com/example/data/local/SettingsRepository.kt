package com.example.data.local

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.AgentMode
import com.example.model.HologramTheme
import com.example.model.ModelProviderConfig
import com.example.model.ProviderType
import com.example.model.SafetyPolicyConfig
import com.example.model.VoiceSettingsConfig
import com.example.model.WakeWordConfig
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.freefallDataStore by preferencesDataStore(name = "freefall_settings")

class SettingsRepository(
    context: Context,
    private val secureKeyStore: SecureKeyStore
) {
    private val dataStore = context.applicationContext.freefallDataStore

    val safetyPolicy: Flow<SafetyPolicyConfig> = dataStore.data.map { prefs ->
        val mode = prefs[KEY_AGENT_MODE]?.let { raw ->
            AgentMode.entries.firstOrNull { it.name == raw }
        }
        val dryRun = prefs[KEY_DRY_RUN] ?: (mode == AgentMode.DRY_RUN)
        SafetyPolicyConfig(
            dryRunEnabled = dryRun,
            requireConfirmSend = prefs[KEY_CONFIRM_SEND] ?: false,
            requireConfirmDelete = prefs[KEY_CONFIRM_DELETE] ?: true,
            requireConfirmPurchase = prefs[KEY_CONFIRM_PURCHASE] ?: true,
            requireConfirmSettings = prefs[KEY_CONFIRM_SETTINGS] ?: false,
            scopedModeEnabled = prefs[KEY_SCOPED_MODE] ?: false,
            allowedPackages = prefs[KEY_ALLOWED_PACKAGES] ?: emptySet(),
            excludedCapturePackages = prefs[KEY_EXCLUDED_CAPTURE_PACKAGES] ?: emptySet(),
            volumePanicEnabled = prefs[KEY_VOLUME_PANIC] ?: true,
            observeUiTree = prefs[KEY_OBSERVE_UI_TREE] ?: true
        )
    }

    val agentMode: Flow<AgentMode> = dataStore.data.map { prefs ->
        val raw = prefs[KEY_AGENT_MODE]
        val parsed = raw?.let { name -> AgentMode.entries.firstOrNull { it.name == name } }
        when {
            parsed != null -> parsed
            prefs[KEY_DRY_RUN] == true -> AgentMode.DRY_RUN
            else -> AgentMode.DRIVE
        }
    }

    val voiceSettings: Flow<VoiceSettingsConfig> = dataStore.data.map { prefs ->
        VoiceSettingsConfig(
            speakReplies = prefs[KEY_SPEAK_REPLIES] ?: true,
            useOpenAiTts = prefs[KEY_USE_OPENAI_TTS] ?: false,
            sttLanguage = prefs[KEY_STT_LANGUAGE]?.takeIf { it.isNotBlank() } ?: "en-US",
            whisperLocalEnabled = prefs[KEY_WHISPER_LOCAL_ENABLED] ?: false,
            whisperLocalUrl = prefs[KEY_WHISPER_LOCAL_URL]?.takeIf { it.isNotBlank() }
                ?: "http://127.0.0.1:8080/v1/audio/transcriptions"
        )
    }

    val activeProviderType: Flow<ProviderType> = dataStore.data.map { prefs ->
        val raw = prefs[KEY_ACTIVE_PROVIDER] ?: ProviderType.BUILTIN_GEMINI.name
        ProviderType.entries.firstOrNull { it.name == raw } ?: ProviderType.BUILTIN_GEMINI
    }

    val providerConfigs: Flow<Map<ProviderType, ModelProviderConfig>> = dataStore.data.map { prefs ->
        ProviderType.entries.associateWith { type ->
            ModelProviderConfig(
                providerType = type,
                modelId = prefs[modelKey(type)] ?: type.defaultModel,
                baseUrl = prefs[baseUrlKey(type)] ?: type.defaultBaseUrl,
                visionEnabled = prefs[visionKey(type)] ?: true,
                hasStoredKey = secureKeyStore.hasApiKey(type)
            )
        }
    }

    val targetAppPackage: Flow<String?> = dataStore.data.map { prefs ->
        prefs[KEY_TARGET_APP]?.takeIf { it.isNotBlank() }
    }

    val mcpConfig: Flow<Triple<Int, Boolean, String>> = dataStore.data.map { prefs ->
        val port = prefs[KEY_MCP_PORT] ?: 7842
        val allowLan = prefs[KEY_MCP_ALLOW_LAN] ?: false
        val token = prefs[KEY_MCP_TOKEN] ?: ""
        Triple(port, allowLan, token)
    }

    val wakeWordConfig: Flow<WakeWordConfig> = dataStore.data.map { prefs ->
        val rawPhrase = prefs[KEY_WAKE_PHRASE]
        val resolvedPhrase = when {
            rawPhrase.isNullOrBlank() -> "JARVIS"
            rawPhrase.equals("Hey Freefall", ignoreCase = true) -> "JARVIS"
            else -> rawPhrase
        }
        WakeWordConfig(
            enabled = prefs[KEY_WAKE_ENABLED] ?: false,
            wakePhrase = resolvedPhrase,
            chimeEnabled = prefs[KEY_WAKE_CHIME] ?: true
        )
    }

    val backgroundServiceEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_BACKGROUND_SERVICE] ?: true
    }

    val overlayHudEnabled: Flow<Boolean> = dataStore.data.map { prefs ->
        prefs[KEY_OVERLAY_HUD_ENABLED] ?: true
    }

    val hologramTheme: Flow<HologramTheme> = dataStore.data.map { prefs ->
        val raw = prefs[KEY_HOLOGRAM_THEME]
        raw?.let { name -> HologramTheme.entries.firstOrNull { it.name == name } }
            ?: HologramTheme.HOLOGRAM_BLUE
    }

    suspend fun ensureMcpToken(): String {
        var resolved = ""
        dataStore.edit { prefs ->
            val current = prefs[KEY_MCP_TOKEN]
            if (current.isNullOrBlank()) {
                val generated = "ff_" + UUID.randomUUID().toString().replace("-", "").take(20)
                prefs[KEY_MCP_TOKEN] = generated
                resolved = generated
            } else {
                resolved = current
            }
        }
        return resolved
    }

    suspend fun regenerateMcpToken(): String {
        val generated = "ff_" + UUID.randomUUID().toString().replace("-", "").take(20)
        dataStore.edit { it[KEY_MCP_TOKEN] = generated }
        return generated
    }

    suspend fun updateMcpSettings(port: Int, allowLan: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_MCP_PORT] = port.coerceIn(1024, 65535)
            prefs[KEY_MCP_ALLOW_LAN] = allowLan
        }
    }

    suspend fun setActiveProvider(providerType: ProviderType) {
        dataStore.edit { it[KEY_ACTIVE_PROVIDER] = providerType.name }
    }

    suspend fun updateProviderProfile(
        providerType: ProviderType,
        modelId: String,
        baseUrl: String,
        visionEnabled: Boolean,
        newApiKey: String?
    ) {
        if (newApiKey != null) {
            secureKeyStore.saveApiKey(providerType, newApiKey)
        }
        dataStore.edit { prefs ->
            prefs[modelKey(providerType)] = modelId.trim().ifEmpty { providerType.defaultModel }
            prefs[baseUrlKey(providerType)] = baseUrl.trim().ifEmpty { providerType.defaultBaseUrl }
            prefs[visionKey(providerType)] = visionEnabled
            prefs[KEY_KEY_REVISION] = (prefs[KEY_KEY_REVISION] ?: 0) + 1
        }
    }

    suspend fun clearProviderKey(providerType: ProviderType) {
        secureKeyStore.deleteApiKey(providerType)
        dataStore.edit { prefs ->
            prefs[KEY_KEY_REVISION] = (prefs[KEY_KEY_REVISION] ?: 0) + 1
        }
    }

    fun readStoredApiKey(providerType: ProviderType): String? = secureKeyStore.getApiKey(providerType)

    suspend fun setDryRun(enabled: Boolean) {
        dataStore.edit { prefs ->
            prefs[KEY_DRY_RUN] = enabled
            if (enabled) {
                prefs[KEY_AGENT_MODE] = AgentMode.DRY_RUN.name
            } else if (prefs[KEY_AGENT_MODE] == AgentMode.DRY_RUN.name) {
                prefs[KEY_AGENT_MODE] = AgentMode.DRIVE.name
            }
        }
    }

    suspend fun setAgentMode(mode: AgentMode) {
        dataStore.edit { prefs ->
            prefs[KEY_AGENT_MODE] = mode.name
            prefs[KEY_DRY_RUN] = (mode == AgentMode.DRY_RUN)
        }
    }

    suspend fun setSpeakReplies(enabled: Boolean) {
        dataStore.edit { it[KEY_SPEAK_REPLIES] = enabled }
    }

    suspend fun setUseOpenAiTts(enabled: Boolean) {
        dataStore.edit { it[KEY_USE_OPENAI_TTS] = enabled }
    }

    suspend fun setSttLanguage(languageTag: String) {
        val cleaned = languageTag.trim().ifEmpty { "en-US" }
        dataStore.edit { it[KEY_STT_LANGUAGE] = cleaned }
    }

    suspend fun setWhisperLocalEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_WHISPER_LOCAL_ENABLED] = enabled }
    }

    suspend fun setWhisperLocalUrl(url: String) {
        val cleaned = url.trim().ifEmpty { "http://127.0.0.1:8080/v1/audio/transcriptions" }
        dataStore.edit { it[KEY_WHISPER_LOCAL_URL] = cleaned }
    }

    suspend fun toggleExcludedCapturePackage(packageName: String) {
        dataStore.edit { prefs ->
            val current = prefs[KEY_EXCLUDED_CAPTURE_PACKAGES]?.toMutableSet() ?: mutableSetOf()
            if (!current.add(packageName)) {
                current.remove(packageName)
            }
            prefs[KEY_EXCLUDED_CAPTURE_PACKAGES] = current
        }
    }

    suspend fun updateSafetyPolicy(transform: (Preferences) -> Unit) {
        dataStore.edit { prefs -> transform(prefs) }
    }

    suspend fun setConfirmSend(enabled: Boolean) {
        dataStore.edit { it[KEY_CONFIRM_SEND] = enabled }
    }

    suspend fun setConfirmDelete(enabled: Boolean) {
        dataStore.edit { it[KEY_CONFIRM_DELETE] = enabled }
    }

    suspend fun setConfirmPurchase(enabled: Boolean) {
        dataStore.edit { it[KEY_CONFIRM_PURCHASE] = enabled }
    }

    suspend fun setConfirmSettings(enabled: Boolean) {
        dataStore.edit { it[KEY_CONFIRM_SETTINGS] = enabled }
    }

    suspend fun setScopedMode(enabled: Boolean) {
        dataStore.edit { it[KEY_SCOPED_MODE] = enabled }
    }

    suspend fun toggleAllowedPackage(packageName: String) {
        dataStore.edit { prefs ->
            val current = prefs[KEY_ALLOWED_PACKAGES]?.toMutableSet() ?: mutableSetOf()
            if (!current.add(packageName)) {
                current.remove(packageName)
            }
            prefs[KEY_ALLOWED_PACKAGES] = current
        }
    }

    suspend fun setVolumePanic(enabled: Boolean) {
        dataStore.edit { it[KEY_VOLUME_PANIC] = enabled }
    }

    suspend fun setObserveUiTree(enabled: Boolean) {
        dataStore.edit { it[KEY_OBSERVE_UI_TREE] = enabled }
    }

    suspend fun setTargetAppPackage(packageName: String?) {
        dataStore.edit { prefs ->
            if (packageName.isNullOrBlank()) {
                prefs.remove(KEY_TARGET_APP)
            } else {
                prefs[KEY_TARGET_APP] = packageName
            }
        }
    }

    suspend fun setWakeWordEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_WAKE_ENABLED] = enabled }
    }

    suspend fun setWakePhrase(phrase: String) {
        val cleaned = phrase.trim().ifEmpty { "JARVIS" }
        dataStore.edit { it[KEY_WAKE_PHRASE] = cleaned }
    }

    suspend fun setWakeChimeEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_WAKE_CHIME] = enabled }
    }

    suspend fun setBackgroundServiceEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_BACKGROUND_SERVICE] = enabled }
    }

    suspend fun setOverlayHudEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_OVERLAY_HUD_ENABLED] = enabled }
    }

    suspend fun setHologramTheme(theme: HologramTheme) {
        dataStore.edit { it[KEY_HOLOGRAM_THEME] = theme.name }
    }

    companion object {
        private val KEY_DRY_RUN = booleanPreferencesKey("dry_run_enabled")
        private val KEY_AGENT_MODE = stringPreferencesKey("agent_mode")
        private val KEY_SPEAK_REPLIES = booleanPreferencesKey("speak_replies")
        private val KEY_USE_OPENAI_TTS = booleanPreferencesKey("use_openai_tts")
        private val KEY_STT_LANGUAGE = stringPreferencesKey("stt_language")
        private val KEY_WHISPER_LOCAL_ENABLED = booleanPreferencesKey("whisper_local_enabled")
        private val KEY_WHISPER_LOCAL_URL = stringPreferencesKey("whisper_local_url")
        private val KEY_CONFIRM_SEND = booleanPreferencesKey("confirm_send")
        private val KEY_CONFIRM_DELETE = booleanPreferencesKey("confirm_delete")
        private val KEY_CONFIRM_PURCHASE = booleanPreferencesKey("confirm_purchase")
        private val KEY_CONFIRM_SETTINGS = booleanPreferencesKey("confirm_settings")
        private val KEY_SCOPED_MODE = booleanPreferencesKey("scoped_mode")
        private val KEY_ALLOWED_PACKAGES = stringSetPreferencesKey("allowed_packages")
        private val KEY_EXCLUDED_CAPTURE_PACKAGES = stringSetPreferencesKey("excluded_capture_packages")
        private val KEY_VOLUME_PANIC = booleanPreferencesKey("volume_panic")
        private val KEY_OBSERVE_UI_TREE = booleanPreferencesKey("observe_ui_tree")
        private val KEY_ACTIVE_PROVIDER = stringPreferencesKey("active_provider")
        private val KEY_TARGET_APP = stringPreferencesKey("target_app_pkg")
        private val KEY_MCP_PORT = intPreferencesKey("mcp_port")
        private val KEY_MCP_ALLOW_LAN = booleanPreferencesKey("mcp_allow_lan")
        private val KEY_MCP_TOKEN = stringPreferencesKey("mcp_token")
        private val KEY_KEY_REVISION = intPreferencesKey("key_revision")
        private val KEY_WAKE_ENABLED = booleanPreferencesKey("wake_word_enabled")
        private val KEY_WAKE_PHRASE = stringPreferencesKey("wake_word_phrase")
        private val KEY_WAKE_CHIME = booleanPreferencesKey("wake_word_chime")
        private val KEY_BACKGROUND_SERVICE = booleanPreferencesKey("background_service_enabled")
        private val KEY_OVERLAY_HUD_ENABLED = booleanPreferencesKey("overlay_hud_enabled")
        private val KEY_HOLOGRAM_THEME = stringPreferencesKey("hologram_theme")

        private fun modelKey(type: ProviderType) = stringPreferencesKey("model_${type.name}")
        private fun baseUrlKey(type: ProviderType) = stringPreferencesKey("base_url_${type.name}")
        private fun visionKey(type: ProviderType) = booleanPreferencesKey("vision_${type.name}")
    }
}
