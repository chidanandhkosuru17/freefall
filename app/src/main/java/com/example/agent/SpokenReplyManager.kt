package com.example.agent

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import android.util.Log
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

class SpokenReplyManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingUtterance: Pair<String, String>? = null

    private var mediaPlayer: MediaPlayer? = null
    private var openAiTtsJob: Job? = null
    private val httpClient by lazy { OkHttpClient() }

    private fun ensureTtsInitialized() {
        if (tts != null) return
        tts = TextToSpeech(context.applicationContext) { status ->
            ttsReady = (status == TextToSpeech.SUCCESS)
            if (ttsReady) {
                pendingUtterance?.let { (text, lang) ->
                    pendingUtterance = null
                    speakLocally(text, lang)
                }
            }
        }
    }

    fun speak(
        text: String,
        languageTag: String,
        useOpenAiTts: Boolean,
        openAiApiKey: String?
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return

        stopImmediately()
        if (useOpenAiTts && !openAiApiKey.isNullOrBlank()) {
            openAiTtsJob = scope.launch {
                val ok = playOpenAiTts(clean, openAiApiKey)
                if (!ok) {
                    speakLocally(clean, languageTag)
                }
            }
        } else {
            speakLocally(clean, languageTag)
        }
    }

    private fun speakLocally(text: String, languageTag: String) {
        ensureTtsInitialized()
        val engine = tts
        if (!ttsReady || engine == null) {
            pendingUtterance = text to languageTag
            return
        }
        val locale = Locale.forLanguageTag(languageTag.ifBlank { "en-US" })
        runCatching { engine.language = locale }
        engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jarvis_${System.currentTimeMillis()}")
    }

    private suspend fun playOpenAiTts(text: String, apiKey: String): Boolean {
        val tempFile = withContext(Dispatchers.IO) {
            try {
                val payload = JSONObject().apply {
                    put("model", "tts-1")
                    put("voice", "alloy")
                    put("input", text.take(1500))
                }
                val request = Request.Builder()
                    .url("https://api.openai.com/v1/audio/speech")
                    .addHeader("Authorization", "Bearer $apiKey")
                    .addHeader("Content-Type", "application/json")
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                httpClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    val bytes = resp.body?.bytes() ?: return@withContext null
                    val outFile = File(context.cacheDir, "jarvis_tts_reply.mp3")
                    outFile.writeBytes(bytes)
                    outFile
                }
            } catch (e: Exception) {
                Log.w(TAG, "OpenAI TTS fallback to device TTS", e)
                null
            }
        } ?: return false

        return try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(tempFile.absolutePath)
                setOnCompletionListener { player ->
                    runCatching { player.release() }
                    if (mediaPlayer === player) mediaPlayer = null
                }
                prepare()
                start()
            }
            mediaPlayer = mp
            true
        } catch (e: Exception) {
            Log.w(TAG, "MediaPlayer failed for OpenAI TTS", e)
            false
        }
    }

    fun stopImmediately() {
        pendingUtterance = null
        openAiTtsJob?.cancel()
        openAiTtsJob = null
        runCatching { tts?.stop() }
        mediaPlayer?.let { mp ->
            runCatching {
                if (mp.isPlaying) mp.stop()
                mp.release()
            }
        }
        mediaPlayer = null
    }

    fun shutdown() {
        stopImmediately()
        runCatching { tts?.shutdown() }
        tts = null
        ttsReady = false
    }

    companion object {
        private const val TAG = "SpokenReplyManager"
    }
}
