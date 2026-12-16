package com.example.agent

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.audiofx.Visualizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.model.SpeakingAudioState
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

class SpokenReplyManager(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var pendingUtterance: Triple<String, String, CompletableDeferred<Unit>?>? = null
    private val inFlightUtterances = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val utteranceTexts = ConcurrentHashMap<String, String>()

    private var mediaPlayer: MediaPlayer? = null
    private var audioVisualizer: Visualizer? = null
    private var openAiTtsJob: Job? = null
    private var waveformJob: Job? = null
    private val httpClient by lazy { OkHttpClient() }

    private val _speakingState = MutableStateFlow(SpeakingAudioState())
    val speakingState: StateFlow<SpeakingAudioState> = _speakingState.asStateFlow()

    @Volatile
    private var activeWordEnergy: Float = 0.72f
    @Volatile
    private var activeWordSeed: Int = 1
    @Volatile
    private var liveVisualizerBands: List<Float>? = null

    fun warmUp() {
        scope.launch {
            ensureTtsInitialized()
        }
    }

    private fun ensureTtsInitialized() {
        if (tts != null) return
        val engineRef = arrayOfNulls<TextToSpeech>(1)
        val created = TextToSpeech(context.applicationContext) { status ->
            ttsReady = (status == TextToSpeech.SUCCESS)
            val engine = engineRef[0]
            if (ttsReady && engine != null) {
                engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        val spokenText = utteranceId?.let { utteranceTexts[it] }.orEmpty()
                        startWaveformSession(spokenText)
                    }

                    override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) {
                        val fullText = utteranceId?.let { utteranceTexts[it] }.orEmpty()
                        val slice = if (start >= 0 && end <= fullText.length && start < end) {
                            fullText.substring(start, end)
                        } else {
                            ""
                        }
                        val vowelBoost = slice.count { it.lowercaseChar() in "aeiouy" }.coerceAtLeast(1)
                        activeWordEnergy = (0.68f + (vowelBoost * 0.08f) + ((end - start).coerceAtMost(8) * 0.03f))
                            .coerceIn(0.65f, 1.0f)
                        activeWordSeed = (start * 31 + end * 17 + frame).coerceAtLeast(1)
                    }

                    override fun onDone(utteranceId: String?) {
                        utteranceId?.let { id ->
                            utteranceTexts.remove(id)
                            inFlightUtterances.remove(id)?.complete(Unit)
                        }
                        stopWaveformSession()
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        utteranceId?.let { id ->
                            utteranceTexts.remove(id)
                            inFlightUtterances.remove(id)?.complete(Unit)
                        }
                        stopWaveformSession()
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        utteranceId?.let { id ->
                            utteranceTexts.remove(id)
                            inFlightUtterances.remove(id)?.complete(Unit)
                        }
                        stopWaveformSession()
                    }
                })
                pendingUtterance?.let { (text, lang, deferred) ->
                    pendingUtterance = null
                    speakLocally(text, lang, deferred)
                }
            } else {
                pendingUtterance?.third?.complete(Unit)
                pendingUtterance = null
            }
        }
        engineRef[0] = created
        tts = created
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
                val ok = playOpenAiTts(clean, openAiApiKey, completion = null)
                if (!ok) {
                    speakLocally(clean, languageTag, completion = null)
                }
            }
        } else {
            speakLocally(clean, languageTag, completion = null)
        }
    }

    suspend fun speakAndAwait(
        text: String,
        languageTag: String,
        useOpenAiTts: Boolean,
        openAiApiKey: String?,
        timeoutMs: Long = 2600L
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return

        stopImmediately()
        val doneSignal = CompletableDeferred<Unit>()

        if (useOpenAiTts && !openAiApiKey.isNullOrBlank()) {
            openAiTtsJob = scope.launch {
                val ok = playOpenAiTts(clean, openAiApiKey, completion = doneSignal)
                if (!ok) {
                    speakLocally(clean, languageTag, completion = doneSignal)
                }
            }
        } else {
            withContext(Dispatchers.Main.immediate) {
                speakLocally(clean, languageTag, completion = doneSignal)
            }
        }

        withTimeoutOrNull(timeoutMs) {
            doneSignal.await()
        }
    }

    private fun speakLocally(
        text: String,
        languageTag: String,
        completion: CompletableDeferred<Unit>?
    ) {
        ensureTtsInitialized()
        val engine = tts
        if (!ttsReady || engine == null) {
            pendingUtterance?.third?.complete(Unit)
            pendingUtterance = Triple(text, languageTag, completion)
            return
        }

        val locale = Locale.forLanguageTag(languageTag.ifBlank { "en-US" })
        runCatching { engine.language = locale }
        val foundMaleVoice = applyMaleVoiceProfile(engine, locale)
        runCatching {
            engine.setPitch(if (foundMaleVoice) 0.92f else 0.82f)
            engine.setSpeechRate(1.04f)
        }

        val utteranceId = "jarvis_${System.currentTimeMillis()}"
        utteranceTexts[utteranceId] = text
        if (completion != null) {
            inFlightUtterances[utteranceId] = completion
        }
        startWaveformSession(text)
        val res = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
        if (res != TextToSpeech.SUCCESS) {
            utteranceTexts.remove(utteranceId)
            inFlightUtterances.remove(utteranceId)?.complete(Unit)
            stopWaveformSession()
        }
    }

    private fun applyMaleVoiceProfile(engine: TextToSpeech, locale: Locale): Boolean {
        val voices = runCatching { engine.voices }.getOrNull() ?: return false
        val langVoices = voices.filter {
            it.locale.language.equals(locale.language, ignoreCase = true)
        }
        val pool = if (langVoices.isNotEmpty()) langVoices else voices.toList()
        if (pool.isEmpty()) return false

        val bestMale = pool.maxByOrNull { scoreMaleVoice(it, locale) } ?: return false
        val score = scoreMaleVoice(bestMale, locale)
        return if (score > 0) {
            runCatching { engine.voice = bestMale }.isSuccess
        } else {
            false
        }
    }

    private fun scoreMaleVoice(voice: Voice, targetLocale: Locale): Int {
        val name = voice.name.lowercase(Locale.ROOT)
        val features = voice.features.orEmpty().joinToString(" ").lowercase(Locale.ROOT)
        var score = 0

        if ("female" in name || "female" in features) score -= 200
        if ("male" in name || "male" in features) score += 120
        if (MALE_VOICE_TOKENS.any { token -> token in name }) score += 90

        if (voice.locale.country.equals(targetLocale.country, ignoreCase = true)) {
            score += 20
        }
        if (!voice.isNetworkConnectionRequired) {
            score += 10
        }
        if (voice.quality >= Voice.QUALITY_NORMAL) {
            score += 5
        }
        return score
    }

    private suspend fun playOpenAiTts(
        text: String,
        apiKey: String,
        completion: CompletableDeferred<Unit>?
    ): Boolean {
        val tempFile = withContext(Dispatchers.IO) {
            try {
                val payload = JSONObject().apply {
                    put("model", "tts-1")
                    put("voice", "onyx")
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
                    releaseVisualizer()
                    stopWaveformSession()
                    runCatching { player.release() }
                    if (mediaPlayer === player) mediaPlayer = null
                    completion?.complete(Unit)
                }
                setOnErrorListener { player, _, _ ->
                    releaseVisualizer()
                    stopWaveformSession()
                    runCatching { player.release() }
                    if (mediaPlayer === player) mediaPlayer = null
                    completion?.complete(Unit)
                    true
                }
                prepare()
                attachVisualizerIfPermitted(audioSessionId)
                startWaveformSession(text)
                start()
            }
            mediaPlayer = mp
            true
        } catch (e: Exception) {
            Log.w(TAG, "MediaPlayer failed for OpenAI TTS", e)
            releaseVisualizer()
            stopWaveformSession()
            false
        }
    }

    private fun attachVisualizerIfPermitted(audioSessionId: Int) {
        releaseVisualizer()
        val hasRecordPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasRecordPerm || audioSessionId == 0) return

        runCatching {
            val sizeRange = Visualizer.getCaptureSizeRange()
            val captureSize = sizeRange[0].coerceAtLeast(128)
            val vis = Visualizer(audioSessionId).apply {
                this.captureSize = captureSize
                setDataCaptureListener(
                    object : Visualizer.OnDataCaptureListener {
                        override fun onWaveFormDataCapture(
                            visualizer: Visualizer?,
                            waveform: ByteArray?,
                            samplingRate: Int
                        ) {
                            if (waveform == null || waveform.isEmpty()) return
                            liveVisualizerBands = downsamplePcmToBands(waveform, BAND_COUNT)
                        }

                        override fun onFftDataCapture(
                            visualizer: Visualizer?,
                            fft: ByteArray?,
                            samplingRate: Int
                        ) = Unit
                    },
                    (Visualizer.getMaxCaptureRate() / 2).coerceAtLeast(10000),
                    true,
                    false
                )
                enabled = true
            }
            audioVisualizer = vis
        }.onFailure {
            liveVisualizerBands = null
        }
    }

    private fun releaseVisualizer() {
        liveVisualizerBands = null
        audioVisualizer?.let { vis ->
            runCatching {
                vis.enabled = false
                vis.release()
            }
        }
        audioVisualizer = null
    }

    private fun startWaveformSession(spokenText: String) {
        waveformJob?.cancel()
        activeWordEnergy = 0.85f
        activeWordSeed = spokenText.length.coerceAtLeast(1)
        val estimatedMaxMs = (spokenText.length * 85L + 1600L).coerceIn(2200L, 16_000L)

        waveformJob = scope.launch {
            val startedMs = System.currentTimeMillis()
            while (isActive) {
                val elapsed = System.currentTimeMillis() - startedMs
                if (elapsed > estimatedMaxMs && mediaPlayer?.isPlaying != true && tts?.isSpeaking != true) {
                    break
                }
                val realBands = liveVisualizerBands
                val bands = if (realBands != null) {
                    realBands
                } else {
                    synthesizeSpeechBands(
                        elapsedMs = elapsed,
                        energy = activeWordEnergy,
                        seed = activeWordSeed
                    )
                }
                activeWordEnergy = (activeWordEnergy * 0.93f).coerceAtLeast(0.42f)
                val avgAmp = bands.average().toFloat().coerceIn(0f, 1f)
                _speakingState.value = SpeakingAudioState(
                    isSpeaking = true,
                    amplitude = avgAmp,
                    bands = bands
                )
                delay(33L)
            }
            _speakingState.value = SpeakingAudioState()
        }
    }

    private fun stopWaveformSession() {
        waveformJob?.cancel()
        waveformJob = null
        liveVisualizerBands = null
        _speakingState.value = SpeakingAudioState()
    }

    fun stopImmediately() {
        pendingUtterance?.third?.complete(Unit)
        pendingUtterance = null
        utteranceTexts.clear()
        inFlightUtterances.values.forEach { it.complete(Unit) }
        inFlightUtterances.clear()
        openAiTtsJob?.cancel()
        openAiTtsJob = null
        releaseVisualizer()
        stopWaveformSession()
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
        private const val BAND_COUNT = 9

        private val MALE_VOICE_TOKENS = listOf(
            "-iol", "-iom", "-rjs", "-gbd", "-fis", "-tpd", "-iom",
            "iol-", "iom-", "rjs-", "gbd-", "fis-",
            "guy", "davis", "andrew", "ryan", "christopher", "george", "daniel", "arthur", "onyx", "echo"
        )

        internal fun downsamplePcmToBands(waveform: ByteArray, bandCount: Int): List<Float> {
            if (waveform.isEmpty() || bandCount <= 0) return SpeakingAudioState.DEFAULT_WAVE_BANDS
            val bucketSize = (waveform.size / bandCount).coerceAtLeast(1)
            return List(bandCount) { idx ->
                val start = idx * bucketSize
                val end = ((idx + 1) * bucketSize).coerceAtMost(waveform.size)
                var maxDev = 0
                for (i in start until end) {
                    val unsignedSample = waveform[i].toInt() and 0xFF
                    val deviation = abs(unsignedSample - 128)
                    if (deviation > maxDev) maxDev = deviation
                }
                (maxDev / 78f).coerceIn(0.14f, 1.0f)
            }
        }

        internal fun synthesizeSpeechBands(elapsedMs: Long, energy: Float, seed: Int): List<Float> {
            val t = elapsedMs / 1000f
            val center = (BAND_COUNT - 1) / 2f
            return List(BAND_COUNT) { idx ->
                val distWeight = 1f - (abs(idx - center) / (center + 1f)) * 0.35f
                val waveA = sin(2.0 * PI * (3.8 * t + idx * 0.27 + seed * 0.13)).toFloat()
                val waveB = sin(2.0 * PI * (6.9 * t - idx * 0.41)).toFloat()
                val cadence = 0.55f + 0.28f * waveA + 0.17f * waveB
                (cadence * energy * distWeight).coerceIn(0.14f, 1.0f)
            }
        }
    }
}
