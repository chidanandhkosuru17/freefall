package com.example.ai

import android.graphics.Bitmap
import com.example.data.local.SettingsRepository
import com.example.model.AgentAction
import com.example.model.ConnectionTestState
import com.example.model.ModelProviderConfig
import com.example.model.PayloadSnapshot
import com.example.model.ProviderType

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
        return when (config.providerType) {
            ProviderType.BUILTIN_GEMINI -> {
                geminiAiClient.planNextStep(
                    stepPromptJson = stepPromptJson,
                    screenshot = if (config.visionEnabled) screenshot else null,
                    thumbnailBase64 = thumbnailBase64,
                    onStreamSnippet = onStreamSnippet
                )
            }
            else -> {
                val apiKey = settingsRepository.readStoredApiKey(config.providerType)
                byomHttpClient.planNextStep(
                    config = config,
                    apiKey = apiKey,
                    stepPromptJson = stepPromptJson,
                    imageBase64 = imageBase64,
                    thumbnailBase64 = thumbnailBase64
                )
            }
        }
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
}
