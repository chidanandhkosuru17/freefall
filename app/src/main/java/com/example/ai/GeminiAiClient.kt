package com.example.ai

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.example.model.AgentAction
import com.example.model.AgentActionType
import com.example.model.ConnectionTestState
import com.example.model.PayloadSnapshot
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

class GeminiAiClient(
    private val appContext: Context? = null
) {

    private val actionSchema = Schema.obj(
        properties = mapOf(
            "action" to Schema.enumeration(
                values = AgentActionType.entries.map { it.name },
                description = "Next atomic phone or UI action"
            ),
            "xNorm" to Schema.double(description = "Normalized X coordinate 0.0 to 1.0", nullable = true),
            "yNorm" to Schema.double(description = "Normalized Y coordinate 0.0 to 1.0", nullable = true),
            "endXNorm" to Schema.double(description = "Normalized scroll end X 0.0 to 1.0", nullable = true),
            "endYNorm" to Schema.double(description = "Normalized scroll end Y 0.0 to 1.0", nullable = true),
            "text" to Schema.string(description = "Text to type for TYPE or TYPE_AND_SUBMIT", nullable = true),
            "targetPackage" to Schema.string(description = "Android package name or app name for LAUNCH_APP", nullable = true),
            "recipient" to Schema.string(description = "Contact name, phone number, or email address", nullable = true),
            "subject" to Schema.string(description = "Email subject line", nullable = true),
            "body" to Schema.string(description = "Message or email body text", nullable = true),
            "settingsTarget" to Schema.string(description = "Settings panel: wifi, bluetooth, internet, volume, display, battery, location, apps, accessibility, main", nullable = true),
            "url" to Schema.string(description = "Web URL for OPEN_URL", nullable = true),
            "targetLabel" to Schema.string(description = "Short human-readable target label"),
            "reasoning" to Schema.string(description = "Concise explanation of why this step advances the goal"),
            "isSensitiveHint" to Schema.boolean(description = "True if action deletes data, authorizes payment, or sends external communication")
        ),
        optionalProperties = listOf(
            "xNorm", "yNorm", "endXNorm", "endYNorm",
            "text", "targetPackage", "recipient", "subject", "body", "settingsTarget", "url"
        )
    )

    private fun buildActionModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = content { text(AgentPromptBuilder.SYSTEM_INSTRUCTION) },
            generationConfig = generationConfig {
                responseMimeType = "application/json"
                responseSchema = actionSchema
                maxOutputTokens = 4096
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private fun buildPingModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                maxOutputTokens = 512
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private val primaryActionModel by lazy {
        buildActionModel("gemini-4-hydrogen", ThinkingLevel.LOW)
    }

    private val fallbackActionModel by lazy {
        buildActionModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL)
    }

    private val primaryQuickAnswerModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            systemInstruction = content {
                text("You are JARVIS, an intelligent, crisp, fast-acting voice assistant. Answer accurately and concisely in 1 to 3 clear sentences suitable for both reading and speaking aloud, in the user's language.")
            },
            generationConfig = generationConfig {
                maxOutputTokens = 1024
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            }
        )
    }

    private val fallbackQuickAnswerModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            systemInstruction = content {
                text("You are JARVIS, an intelligent, crisp, fast-acting voice assistant. Answer accurately and concisely in 1 to 3 clear sentences suitable for both reading and speaking aloud, in the user's language.")
            },
            generationConfig = generationConfig {
                maxOutputTokens = 1024
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    private val primaryPingModel by lazy {
        buildPingModel("gemini-4-hydrogen", ThinkingLevel.LOW)
    }

    private val fallbackPingModel by lazy {
        buildPingModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL)
    }

    private val primarySpeechModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = generationConfig {
                maxOutputTokens = 256
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.MINIMAL
                }
            }
        )
    }

    private val fallbackSpeechModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = generationConfig {
                maxOutputTokens = 512
                thinkingConfig = thinkingConfig {
                    thinkingLevel = ThinkingLevel.LOW
                }
            }
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in message }
        }
        return false
    }

    private suspend fun <T> executePrimaryWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        primaryTimeoutMs: Long,
        fallbackTimeoutMs: Long,
        block: suspend (GenerativeModel, String) -> T
    ): T {
        try {
            return withTimeout(primaryTimeoutMs) { block(primary, PRIMARY_MODEL_ID) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary Gemini timed out; falling back to $FALLBACK_MODEL_ID", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary Gemini transient error; falling back to $FALLBACK_MODEL_ID", e)
        }
        return withTimeout(fallbackTimeoutMs) { block(fallback, FALLBACK_MODEL_ID) }
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        primaryTimeoutMs: Long = PRIMARY_TIMEOUT_MS,
        fallbackTimeoutMs: Long = FALLBACK_TIMEOUT_MS,
        block: suspend (GenerativeModel, String) -> T
    ): T {
        return try {
            executePrimaryWithFallback(primary, fallback, primaryTimeoutMs, fallbackTimeoutMs, block)
        } catch (e: TimeoutCancellationException) {
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = e.message.orEmpty()
            if (!isAuthOrTokenExpiryMessage(msg)) {
                throw e
            }
            val ctx = appContext ?: throw e
            Log.w(TAG, "Built-in Gemini hit token/App Check error; force-refreshing token and retrying", e)
            val refreshed = forceRefreshAppCheckToken(ctx)
            if (refreshed.isFailure) {
                throw IllegalStateException(
                    "Built-in Gemini App Check token could not be refreshed (${refreshed.exceptionOrNull()?.localizedMessage ?: msg}). Tap Refresh Token in Models.",
                    e
                )
            }
            try {
                executePrimaryWithFallback(primary, fallback, primaryTimeoutMs, fallbackTimeoutMs, block)
            } catch (retryErr: Exception) {
                if (retryErr is CancellationException) throw retryErr
                val retryMsg = retryErr.localizedMessage ?: retryErr.message ?: msg
                if (isAuthOrTokenExpiryMessage(retryMsg)) {
                    throw IllegalStateException(
                        "Built-in Gemini attestation/key rejected after token refresh ($retryMsg). Tap Refresh Token in Models or reopen app.",
                        retryErr
                    )
                }
                throw retryErr
            }
        }
    }

    suspend fun planNextStep(
        stepPromptJson: String,
        screenshot: Bitmap?,
        thumbnailBase64: String?,
        onStreamSnippet: (String) -> Unit
    ): Pair<AgentAction, PayloadSnapshot> {
        val startedMs = System.currentTimeMillis()
        var usedModel = PRIMARY_MODEL_ID

        val rawJson = runWithFallback(primaryActionModel, fallbackActionModel) { model, label ->
            usedModel = label
            val promptContent = content {
                if (screenshot != null) {
                    image(screenshot)
                }
                text(stepPromptJson)
            }
            val buffer = StringBuilder()
            model.generateContentStream(promptContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onStreamSnippet(buffer.toString())
                }
            }
            buffer.toString()
        }

        if (rawJson.isBlank()) {
            throw IllegalStateException("Built-in Gemini returned an empty response.")
        }

        val latency = System.currentTimeMillis() - startedMs
        val parsed = AgentPromptBuilder.parseActionJson(rawJson)
        val snapshot = PayloadSnapshot(
            requestJson = stepPromptJson,
            rawResponseJson = rawJson,
            latencyMs = latency,
            modelLabel = "Firebase AI ($usedModel)",
            thumbnailBase64 = thumbnailBase64
        )
        return parsed to snapshot
    }

    suspend fun testConnection(): ConnectionTestState {
        val startedMs = System.currentTimeMillis()
        return try {
            var usedModel = PRIMARY_MODEL_ID
            val reply = runWithFallback(primaryPingModel, fallbackPingModel) { model, label ->
                usedModel = label
                val buffer = StringBuilder()
                model.generateContentStream("Reply with OK").collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString()
            }
            val elapsed = System.currentTimeMillis() - startedMs
            if (reply.isNotBlank()) {
                ConnectionTestState.Success("App Check + $usedModel verified", elapsed)
            } else {
                ConnectionTestState.Failure("Model returned empty response.")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Built-in Gemini connection test failed", e)
            ConnectionTestState.Failure(e.localizedMessage ?: "Firebase AI call failed.")
        }
    }

    suspend fun refreshTokenAndTest(): ConnectionTestState {
        val ctx = appContext
        if (ctx != null) {
            val refreshRes = forceRefreshAppCheckToken(ctx)
            if (refreshRes.isFailure) {
                return ConnectionTestState.Failure(
                    "Token refresh failed: ${refreshRes.exceptionOrNull()?.localizedMessage ?: "App Check error"}"
                )
            }
        }
        return testConnection()
    }

    suspend fun answerDirectQuestion(
        question: String,
        userLanguage: String,
        onStreamSnippet: (String) -> Unit
    ): Pair<String, PayloadSnapshot> {
        val startedMs = System.currentTimeMillis()
        var usedModel = PRIMARY_MODEL_ID
        val promptText = "User language: $userLanguage\nRequest: $question"

        val answer = runWithFallback(
            primary = primaryQuickAnswerModel,
            fallback = fallbackQuickAnswerModel,
            primaryTimeoutMs = QUICK_PRIMARY_TIMEOUT_MS,
            fallbackTimeoutMs = QUICK_FALLBACK_TIMEOUT_MS
        ) { model, label ->
            usedModel = label
            val buffer = StringBuilder()
            model.generateContentStream(promptText).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onStreamSnippet(buffer.toString())
                }
            }
            buffer.toString().trim()
        }

        if (answer.isBlank()) {
            throw IllegalStateException("Built-in Gemini returned an empty response.")
        }

        val latency = System.currentTimeMillis() - startedMs
        val snapshot = PayloadSnapshot(
            requestJson = promptText,
            rawResponseJson = answer,
            latencyMs = latency,
            modelLabel = "Firebase AI Quick ($usedModel)",
            thumbnailBase64 = null
        )
        return answer to snapshot
    }

    suspend fun transcribeAudio(wavBytes: ByteArray): String {
        if (wavBytes.size <= 44) return ""
        return try {
            val reply = runWithFallback(primarySpeechModel, fallbackSpeechModel) { model, _ ->
                val prompt = content {
                    inlineData(wavBytes, "audio/wav")
                    text("Transcribe the user's spoken voice command verbatim in plain text. If only silence or background noise is heard, return an empty string.")
                }
                val buffer = StringBuilder()
                model.generateContentStream(prompt).collect { chunk ->
                    buffer.append(chunk.text.orEmpty())
                }
                buffer.toString().trim()
            }
            reply.trim().trim('"', '\'')
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Audio transcription fallback failed", e)
            ""
        }
    }

    companion object {
        private const val TAG = "GeminiAiClient"
        private const val PRIMARY_MODEL_ID = "gemini-4-hydrogen"
        private const val FALLBACK_MODEL_ID = "gemini-3.5-flash-lite"
        private const val PRIMARY_TIMEOUT_MS = 18_000L
        private const val FALLBACK_TIMEOUT_MS = 30_000L
        private const val QUICK_PRIMARY_TIMEOUT_MS = 12_000L
        private const val QUICK_FALLBACK_TIMEOUT_MS = 24_000L

        private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
        private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
            "unavailable", "overloaded", "high demand", "resource exhausted",
            "resource_exhausted", "quota", "rate limit", "too many requests", "deadline exceeded"
        )
        private val AUTH_OR_TOKEN_EXPIRY_PHRASES = listOf(
            "app check",
            "appcheck",
            "api_key_invalid",
            "api key expired",
            "api_key_expired",
            "expired",
            "unauthenticated",
            "unauthorized",
            "permission_denied",
            "attestation"
        )

        fun isAuthOrTokenExpiryMessage(message: String?): Boolean {
            val lower = message.orEmpty().lowercase()
            if (lower.isBlank()) return false
            if (Regex("\\b(?:401|403)\\b").containsMatchIn(lower)) return true
            return AUTH_OR_TOKEN_EXPIRY_PHRASES.any { it in lower }
        }
    }
}
