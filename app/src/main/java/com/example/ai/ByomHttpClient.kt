package com.example.ai

import android.util.Log
import com.example.model.AgentAction
import com.example.model.ConnectionTestState
import com.example.model.ModelProviderConfig
import com.example.model.PayloadSnapshot
import com.example.model.ProviderType
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class ApiKeyExpiredOrInvalidException(
    val providerType: ProviderType,
    val statusCode: Int?,
    message: String
) : IOException(message)

class ByomHttpClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build()

    suspend fun planNextStep(
        config: ModelProviderConfig,
        apiKey: String?,
        stepPromptJson: String,
        imageBase64: String?,
        thumbnailBase64: String?
    ): Pair<AgentAction, PayloadSnapshot> = withContext(Dispatchers.IO) {
        if (config.providerType.requiresApiKey && apiKey.isNullOrBlank()) {
            throw ApiKeyExpiredOrInvalidException(
                config.providerType,
                null,
                "${config.providerType.label} requires an API key."
            )
        }

        val startedMs = System.currentTimeMillis()
        val effectiveImage = if (config.visionEnabled) imageBase64 else null

        val (request, sanitizedRequestJson) = when (config.providerType) {
            ProviderType.ANTHROPIC -> buildAnthropicRequest(config, apiKey.orEmpty(), stepPromptJson, effectiveImage)
            ProviderType.CUSTOM_GEMINI -> buildCustomGeminiRequest(config, apiKey.orEmpty(), stepPromptJson, effectiveImage)
            ProviderType.OPENAI,
            ProviderType.OPENROUTER,
            ProviderType.OLLAMA_LOCAL -> buildOpenAiCompatibleRequest(config, apiKey, stepPromptJson, effectiveImage)
            ProviderType.BUILTIN_GEMINI -> error("BUILTIN_GEMINI is handled by GeminiAiClient")
        }

        val rawResponseBody = executeCall(config.providerType, request)
        val extractedContent = extractContentFromResponse(config.providerType, rawResponseBody)
        val parsedAction = AgentPromptBuilder.parseActionJson(extractedContent)
        val latency = System.currentTimeMillis() - startedMs

        parsedAction to PayloadSnapshot(
            requestJson = sanitizedRequestJson,
            rawResponseJson = rawResponseBody,
            latencyMs = latency,
            modelLabel = "${config.providerType.label} (${config.modelId})",
            thumbnailBase64 = thumbnailBase64
        )
    }

    suspend fun testConnection(
        config: ModelProviderConfig,
        apiKey: String?
    ): ConnectionTestState = withContext(Dispatchers.IO) {
        if (config.providerType.requiresApiKey && apiKey.isNullOrBlank()) {
            return@withContext ConnectionTestState.Failure("API key not configured.")
        }
        val startedMs = System.currentTimeMillis()
        try {
            val pingPrompt = "Reply with JSON: {\"action\":\"DONE\",\"targetLabel\":\"ping\",\"reasoning\":\"ok\",\"isSensitiveHint\":false}"
            val (request, _) = when (config.providerType) {
                ProviderType.ANTHROPIC -> buildAnthropicRequest(config, apiKey.orEmpty(), pingPrompt, null)
                ProviderType.CUSTOM_GEMINI -> buildCustomGeminiRequest(config, apiKey.orEmpty(), pingPrompt, null)
                ProviderType.OPENAI,
                ProviderType.OPENROUTER,
                ProviderType.OLLAMA_LOCAL -> buildOpenAiCompatibleRequest(config, apiKey, pingPrompt, null)
                ProviderType.BUILTIN_GEMINI -> error("Handled by GeminiAiClient")
            }
            val body = executeCall(config.providerType, request)
            val elapsed = System.currentTimeMillis() - startedMs
            if (body.isNotBlank()) {
                ConnectionTestState.Success("${config.modelId} reachable", elapsed)
            } else {
                ConnectionTestState.Failure("Empty response from endpoint.")
            }
        } catch (e: Exception) {
            Log.e(TAG, "BYOM connection test failed", e)
            ConnectionTestState.Failure(e.localizedMessage ?: "Connection failed.")
        }
    }

    private fun buildOpenAiCompatibleRequest(
        config: ModelProviderConfig,
        apiKey: String?,
        stepPromptJson: String,
        imageBase64: String?
    ): Pair<Request, String> {
        val base = config.baseUrl.trimEnd('/')
        val url = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"

        val userContent = if (imageBase64 != null) {
            JSONArray().apply {
                put(JSONObject().put("type", "text").put("text", stepPromptJson))
                put(
                    JSONObject()
                        .put("type", "image_url")
                        .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$imageBase64"))
                )
            }
        } else {
            stepPromptJson
        }

        val payload = JSONObject().apply {
            put("model", config.modelId)
            put("temperature", 0.1)
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().put("role", "system").put("content", AgentPromptBuilder.SYSTEM_INSTRUCTION))
                    put(JSONObject().put("role", "user").put("content", userContent))
                }
            )
            if (config.providerType != ProviderType.OLLAMA_LOCAL) {
                put("response_format", JSONObject().put("type", "json_object"))
            }
        }

        val builder = Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))

        if (!apiKey.isNullOrBlank()) {
            builder.addHeader("Authorization", "Bearer $apiKey")
        }
        if (config.providerType == ProviderType.OPENROUTER) {
            builder.addHeader("X-Title", "Freefall Android")
        }

        val sanitized = JSONObject(payload.toString()).apply {
            if (imageBase64 != null) put("attachedImageBytes", imageBase64.length)
        }.toString(2)
        return builder.build() to sanitized
    }

    private fun buildAnthropicRequest(
        config: ModelProviderConfig,
        apiKey: String,
        stepPromptJson: String,
        imageBase64: String?
    ): Pair<Request, String> {
        val base = config.baseUrl.trimEnd('/')
        val url = if (base.endsWith("/messages")) base else "$base/messages"

        val contentBlocks = JSONArray().apply {
            if (imageBase64 != null) {
                put(
                    JSONObject()
                        .put("type", "image")
                        .put(
                            "source",
                            JSONObject()
                                .put("type", "base64")
                                .put("media_type", "image/jpeg")
                                .put("data", imageBase64)
                        )
                )
            }
            put(JSONObject().put("type", "text").put("text", stepPromptJson))
        }

        val payload = JSONObject().apply {
            put("model", config.modelId)
            put("max_tokens", 1024)
            put("system", AgentPromptBuilder.SYSTEM_INSTRUCTION)
            put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", contentBlocks)))
        }

        val request = Request.Builder()
            .url(url)
            .addHeader("x-api-key", apiKey)
            .addHeader("anthropic-version", "2023-06-01")
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val sanitized = JSONObject().apply {
            put("model", config.modelId)
            put("prompt", stepPromptJson)
            put("hasScreenshot", imageBase64 != null)
        }.toString(2)
        return request to sanitized
    }

    private fun buildCustomGeminiRequest(
        config: ModelProviderConfig,
        apiKey: String,
        stepPromptJson: String,
        imageBase64: String?
    ): Pair<Request, String> {
        val base = config.baseUrl.trimEnd('/')
        val url = "$base/models/${config.modelId}:generateContent?key=$apiKey"

        val parts = JSONArray().apply {
            if (imageBase64 != null) {
                put(
                    JSONObject().put(
                        "inline_data",
                        JSONObject()
                            .put("mime_type", "image/jpeg")
                            .put("data", imageBase64)
                    )
                )
            }
            put(JSONObject().put("text", "${AgentPromptBuilder.SYSTEM_INSTRUCTION}\n\n$stepPromptJson"))
        }

        val payload = JSONObject().apply {
            put("contents", JSONArray().put(JSONObject().put("parts", parts)))
            put(
                "generationConfig",
                JSONObject().put("responseMimeType", "application/json")
            )
        }

        val request = Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return request to stepPromptJson
    }

    private fun executeCall(providerType: ProviderType, request: Request): String {
        client.newCall(request).execute().use { response ->
            val bodyStr = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                if (isExpiredOrInvalidKeyResponse(response.code, bodyStr)) {
                    throw ApiKeyExpiredOrInvalidException(
                        providerType = providerType,
                        statusCode = response.code,
                        message = "${providerType.label} API key expired or rejected (HTTP ${response.code})."
                    )
                }
                throw IOException("HTTP ${response.code}: ${bodyStr.take(300)}")
            }
            return bodyStr
        }
    }

    private fun extractContentFromResponse(providerType: ProviderType, rawBody: String): String {
        val root = JSONObject(rawBody)
        return when (providerType) {
            ProviderType.ANTHROPIC -> {
                val contentArr = root.getJSONArray("content")
                (0 until contentArr.length())
                    .map { contentArr.getJSONObject(it) }
                    .firstOrNull { it.optString("type") == "text" }
                    ?.optString("text")
                    ?: throw IllegalStateException("No text block in Anthropic response")
            }
            ProviderType.CUSTOM_GEMINI -> {
                root.getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text")
            }
            ProviderType.OPENAI,
            ProviderType.OPENROUTER,
            ProviderType.OLLAMA_LOCAL -> {
                root.getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content")
            }
            ProviderType.BUILTIN_GEMINI -> rawBody
        }
    }

    companion object {
        private const val TAG = "ByomHttpClient"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val KEY_EXPIRY_PHRASES = listOf(
            "api_key_invalid",
            "api key expired",
            "api_key_expired",
            "key expired",
            "invalid_api_key",
            "incorrect api key",
            "invalid api key",
            "invalid x-api-key",
            "authentication_error"
        )

        fun isExpiredOrInvalidKeyResponse(statusCode: Int?, body: String): Boolean {
            if (statusCode == 401 || statusCode == 403) return true
            val lower = body.lowercase()
            return KEY_EXPIRY_PHRASES.any { it in lower }
        }
    }
}
