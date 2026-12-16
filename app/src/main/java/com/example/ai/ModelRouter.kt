package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.data.local.SettingsRepository
import com.example.model.AgentAction
import com.example.model.ConnectionTestState
import com.example.model.ModelProviderConfig
import com.example.model.PayloadSnapshot
import com.example.model.ProviderType
import kotlinx.coroutines.CancellationException

class ModelRouter(
    private val geminiAiClient: GeminiAiClient,
    private val byomHttpClient: ByomHttpClient,
    private val settingsRepository: SettingsRepository
) {
    suspend fun planNextStep(
        config: ModelProviderConfig,
        stepPromptJson: String,
        screenshot: Bitmap?,
        imageBase64: String?,
        thumbnailBase64: String?,
        onStreamSnippet: (String) -> Unit
    ): Pair<AgentAction, PayloadSnapshot> {
        if (config.providerType == ProviderType.BUILTIN_GEMINI) {
            return geminiAiClient.planNextStep(
                stepPromptJson = stepPromptJson,
                screenshot = if (config.visionEnabled) screenshot else null,
                thumbnailBase64 = thumbnailBase64,
                onStreamSnippet = onStreamSnippet
            )
        }

        val apiKey = settingsRepository.readStoredApiKey(config.providerType)
        return try {
            byomHttpClient.planNextStep(
                config = config,
                apiKey = apiKey,
                stepPromptJson = stepPromptJson,
                imageBase64 = imageBase64,
                thumbnailBase64 = thumbnailBase64
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!shouldAutoSwitchToBuiltinGemini(config.providerType, e)) {
                throw e
            }
            Log.w(TAG, "${config.providerType.label} key expired/invalid; auto-switching to keyless Built-in Gemini", e)
            settingsRepository.setActiveProvider(ProviderType.BUILTIN_GEMINI)
            val (action, fallbackSnapshot) = geminiAiClient.planNextStep(
                stepPromptJson = stepPromptJson,
                screenshot = if (config.visionEnabled) screenshot else null,
                thumbnailBase64 = thumbnailBase64,
                onStreamSnippet = onStreamSnippet
            )
            val notice = "Auto-switched to keyless Built-in Gemini (${config.providerType.label} key expired or missing)."
            action to fallbackSnapshot.copy(
                autoSwitchedFrom = config.providerType,
                failoverNotice = notice
            )
        }
    }

    suspend fun answerDirectQuestion(
        config: ModelProviderConfig = ModelProviderConfig(),
        question: String,
        userLanguage: String,
        onStreamSnippet: (String) -> Unit
    ): Pair<String, PayloadSnapshot> {
        var failoverNotice: String? = null
        var switchedFrom: ProviderType? = null
        if (config.providerType != ProviderType.BUILTIN_GEMINI && config.providerType.requiresApiKey) {
            val apiKey = settingsRepository.readStoredApiKey(config.providerType)
            if (apiKey.isNullOrBlank()) {
                settingsRepository.setActiveProvider(ProviderType.BUILTIN_GEMINI)
                switchedFrom = config.providerType
                failoverNotice = "Auto-switched to keyless Built-in Gemini (${config.providerType.label} key missing)."
            }
        }
        val (answer, snapshot) = geminiAiClient.answerDirectQuestion(question, userLanguage, onStreamSnippet)
        return answer to snapshot.copy(
            autoSwitchedFrom = switchedFrom ?: snapshot.autoSwitchedFrom,
            failoverNotice = failoverNotice ?: snapshot.failoverNotice
        )
    }

    suspend fun testConnection(config: ModelProviderConfig): ConnectionTestState {
        return when (config.providerType) {
            ProviderType.BUILTIN_GEMINI -> geminiAiClient.testConnection()
            else -> {
                val apiKey = settingsRepository.readStoredApiKey(config.providerType)
                byomHttpClient.testConnection(config, apiKey)
            }
        }
    }

    suspend fun refreshBuiltinGeminiTokenAndTest(): ConnectionTestState =
        geminiAiClient.refreshTokenAndTest()

    companion object {
        private const val TAG = "ModelRouter"

        fun shouldAutoSwitchToBuiltinGemini(providerType: ProviderType, error: Throwable): Boolean {
            if (providerType == ProviderType.BUILTIN_GEMINI) return false
            if (error is ApiKeyExpiredOrInvalidException) return true
            val msg = error.message.orEmpty().lowercase()
            return msg.contains("requires an api key") ||
                ByomHttpClient.isExpiredOrInvalidKeyResponse(null, msg) ||
                Regex("\\b(?:401|403)\\b").containsMatchIn(msg)
        }
    }
}

