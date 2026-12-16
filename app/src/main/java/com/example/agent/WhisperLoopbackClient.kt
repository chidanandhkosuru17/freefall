package com.example.agent

import android.util.Log
import java.io.IOException
import java.net.Proxy
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

object WhisperLoopbackClient {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    fun isLoopbackUrl(rawUrl: String): Boolean = validateLoopbackUrl(rawUrl) != null

    fun validateLoopbackUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return null
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase()?.trim('[', ']') ?: return null
        if (host != "127.0.0.1" && host != "localhost" && host != "::1") {
            return null
        }
        return trimmed
    }

    suspend fun transcribeWav(
        rawUrl: String,
        wavBytes: ByteArray,
        languageTag: String
    ): String = withContext(Dispatchers.IO) {
        val safeUrl = validateLoopbackUrl(rawUrl)
            ?: throw SecurityException("Local Whisper refused: only loopback 127.0.0.1 / localhost is permitted.")

        val isoLang = languageTag.trim().substringBefore('-').lowercase().ifEmpty { "en" }
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file",
                "speech.wav",
                wavBytes.toRequestBody("audio/wav".toMediaType())
            )
            .addFormDataPart("model", "whisper-1")
            .addFormDataPart("language", isoLang)
            .build()

        val request = Request.Builder()
            .url(safeUrl)
            .post(multipart)
            .build()

        try {
            client.newCall(request).execute().use { response ->
                if (response.isRedirect) {
                    throw SecurityException("Local Whisper refused HTTP redirect for on-device privacy.")
                }
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IOException("Whisper HTTP ${response.code}: ${body.take(180)}")
                }
                val json = JSONObject(body)
                json.optString("text", "").trim()
            }
        } catch (e: SecurityException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Local Whisper transcription failed", e)
            ""
        }
    }

    private const val TAG = "WhisperLoopbackClient"
}
