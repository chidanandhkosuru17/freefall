package com.example.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.ai.GeminiAiClient
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface VoiceState {
    data object Idle : VoiceState
    data class Listening(val partialText: String = "", val rmsDb: Float = 0f) : VoiceState
    data class Result(val text: String) : VoiceState
    data class Error(val message: String) : VoiceState
}

class VoiceInputManager(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val geminiClient = GeminiAiClient(context.applicationContext)

    private var recognizer: SpeechRecognizer? = null
    private var audioFallbackJob: Job? = null
    private var latestPartial: String = ""
    private var activeResultCallback: ((String) -> Unit)? = null
    private var isStartingSession = false

    @Volatile
    private var configuredLanguageTag: String = "en-US"
    @Volatile
    private var configuredWhisperLocal: Boolean = false
    @Volatile
    private var configuredWhisperUrl: String = "http://127.0.0.1:8080/v1/audio/transcriptions"
    @Volatile
    private var pushToTalkHeld: Boolean = false

    private val _voiceState = MutableStateFlow<VoiceState>(VoiceState.Idle)
    val voiceState: StateFlow<VoiceState> = _voiceState.asStateFlow()

    fun configureVoiceOptions(
        languageTag: String,
        whisperLocalEnabled: Boolean,
        whisperLocalUrl: String
    ) {
        configuredLanguageTag = languageTag.trim().ifEmpty { "en-US" }
        configuredWhisperLocal = whisperLocalEnabled
        configuredWhisperUrl = whisperLocalUrl.trim().ifEmpty { "http://127.0.0.1:8080/v1/audio/transcriptions" }
    }

    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun isSpeechRecognitionAvailable(): Boolean =
        SpeechRecognizer.isRecognitionAvailable(context)

    fun startPushToTalk(delayMs: Long = 0L, onFinalResult: (String) -> Unit) {
        pushToTalkHeld = true
        startListening(delayMs = delayMs, onFinalResult = onFinalResult)
    }

    fun releasePushToTalk() {
        if (!pushToTalkHeld) return
        pushToTalkHeld = false
        mainHandler.post {
            if (_voiceState.value !is VoiceState.Listening) return@post
            if (recognizer != null) {
                runCatching { recognizer?.stopListening() }
                mainHandler.postDelayed({
                    if (_voiceState.value is VoiceState.Listening) {
                        stopListening()
                    }
                }, 420L)
            }
            // AudioRecord fallback checks `pushToTalkHeld` when held; setting false lets silence/finish finalize it.
        }
    }

    fun startListening(delayMs: Long = 0L, onFinalResult: (String) -> Unit) {
        mainHandler.post {
            if (!hasMicPermission()) {
                pushToTalkHeld = false
                _voiceState.value = VoiceState.Error("Microphone permission required.")
                return@post
            }
            stopInternal()
            latestPartial = ""
            activeResultCallback = onFinalResult
            _voiceState.value = VoiceState.Listening()

            val launchBlock = Runnable {
                if (!hasMicPermission()) {
                    pushToTalkHeld = false
                    _voiceState.value = VoiceState.Error("Microphone permission required.")
                    return@Runnable
                }
                if (configuredWhisperLocal) {
                    startDirectMicFallback(onFinalResult, useWhisperLocal = true)
                } else if (isSpeechRecognitionAvailable()) {
                    startPlatformRecognizer(onFinalResult)
                } else {
                    startDirectMicFallback(onFinalResult, useWhisperLocal = false)
                }
            }
            if (delayMs > 0L) {
                isStartingSession = true
                mainHandler.postDelayed({
                    isStartingSession = false
                    launchBlock.run()
                }, delayMs)
            } else {
                launchBlock.run()
            }
        }
    }

    private fun startPlatformRecognizer(onFinalResult: (String) -> Unit) {
        try {
            val sr = SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
            recognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _voiceState.value = VoiceState.Listening(partialText = latestPartial)
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {
                    val current = _voiceState.value
                    if (current is VoiceState.Listening) {
                        _voiceState.value = current.copy(rmsDb = rmsdB.coerceIn(0f, 12f))
                    }
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {}

                override fun onError(error: Int) {
                    val rescued = latestPartial.trim()
                    destroyRecognizerOnly()

                    if (rescued.isNotEmpty() &&
                        (error == SpeechRecognizer.ERROR_NO_MATCH ||
                            error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                            error == SpeechRecognizer.ERROR_CLIENT)
                    ) {
                        latestPartial = ""
                        _voiceState.value = VoiceState.Result(rescued)
                        onFinalResult(rescued)
                        return
                    }

                    // Fall back to direct AudioRecord + Gemini speech transcription if recognizer service fails
                    val shouldFallbackToAudio = error == SpeechRecognizer.ERROR_AUDIO ||
                        error == SpeechRecognizer.ERROR_CLIENT ||
                        error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY ||
                        error == SpeechRecognizer.ERROR_NETWORK ||
                        error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                        error == SpeechRecognizer.ERROR_SERVER
                    if (shouldFallbackToAudio) {
                        Log.w(TAG, "SpeechRecognizer error=$error; switching to direct mic capture")
                        startDirectMicFallback(onFinalResult)
                        return
                    }

                    val msg = when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
                        SpeechRecognizer.ERROR_NO_MATCH -> "No speech heard. Tap orb and speak again."
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Listening timed out. Tap orb to retry."
                        else -> "Speech error ($error). Tap orb to retry."
                    }
                    Log.w(TAG, "SpeechRecognizer error: $msg")
                    _voiceState.value = VoiceState.Error(msg)
                }

                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val best = matches?.firstOrNull()?.trim().orEmpty().ifEmpty { latestPartial.trim() }
                    latestPartial = ""
                    destroyRecognizerOnly()
                    if (best.isNotEmpty()) {
                        _voiceState.value = VoiceState.Result(best)
                        onFinalResult(best)
                    } else {
                        _voiceState.value = VoiceState.Error("No speech detected. Tap orb to retry.")
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isNotEmpty()) {
                        latestPartial = partial
                        val currentRms = (_voiceState.value as? VoiceState.Listening)?.rmsDb ?: 0f
                        _voiceState.value = VoiceState.Listening(partialText = partial, rmsDb = currentRms)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val langTag = configuredLanguageTag
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, langTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 1500L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2200L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
            }
            sr.startListening(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Platform SpeechRecognizer failed; trying direct mic fallback", e)
            destroyRecognizerOnly()
            startDirectMicFallback(onFinalResult, useWhisperLocal = configuredWhisperLocal)
        }
    }

    private fun startDirectMicFallback(
        onFinalResult: (String) -> Unit,
        useWhisperLocal: Boolean = configuredWhisperLocal
    ) {
        audioFallbackJob?.cancel()
        if (!hasMicPermission()) {
            pushToTalkHeld = false
            _voiceState.value = VoiceState.Error("Microphone permission required.")
            return
        }
        if (useWhisperLocal && !WhisperLoopbackClient.isLoopbackUrl(configuredWhisperUrl)) {
            pushToTalkHeld = false
            _voiceState.value = VoiceState.Error("Local Whisper allows 127.0.0.1 only.")
            return
        }
        audioFallbackJob = scope.launch {
            _voiceState.value = VoiceState.Listening(
                partialText = if (useWhisperLocal) "Whisper local..." else "Listening..."
            )
            val wavBytes = withContext(Dispatchers.IO) {
                recordPcmAsWav()
            }
            if (wavBytes == null) {
                _voiceState.value = VoiceState.Error("Unable to access microphone.")
                return@launch
            }
            _voiceState.value = VoiceState.Listening(
                partialText = if (useWhisperLocal) "Whisper 127.0.0.1..." else "Processing voice..."
            )
            val transcript = try {
                if (useWhisperLocal) {
                    WhisperLoopbackClient.transcribeWav(
                        rawUrl = configuredWhisperUrl,
                        wavBytes = wavBytes,
                        languageTag = configuredLanguageTag
                    )
                } else {
                    withContext(Dispatchers.IO) {
                        geminiClient.transcribeAudio(wavBytes)
                    }
                }
            } catch (sec: SecurityException) {
                _voiceState.value = VoiceState.Error(sec.message ?: "Loopback-only Whisper error")
                return@launch
            }
            if (transcript.isNotBlank()) {
                _voiceState.value = VoiceState.Result(transcript)
                onFinalResult(transcript)
            } else {
                _voiceState.value = VoiceState.Error(
                    if (useWhisperLocal) "Local Whisper returned empty speech." else "Couldn't hear words. Tap orb and speak clearly."
                )
            }
        }
    }

    private fun recordPcmAsWav(): ByteArray? {
        val sampleRate = 16_000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        } catch (e: SecurityException) {
            Log.e(TAG, "Mic permission denied for AudioRecord", e)
            return null
        } catch (e: Exception) {
            Log.e(TAG, "AudioRecord init failed", e)
            return null
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            return null
        }

        val pcmOut = ByteArrayOutputStream()
        val buf = ByteArray(minBuf)
        val startedMs = System.currentTimeMillis()
        var speechDetected = false
        var lastSoundMs = startedMs

        try {
            recorder.startRecording()
            while (coroutineIsActive()) {
                val read = recorder.read(buf, 0, buf.size)
                if (read > 0) {
                    pcmOut.write(buf, 0, read)
                    val peak = computePeakAmplitude(buf, read)
                    val rms = if (peak > 1) (log10(peak.toDouble()) * 2.5).toFloat().coerceIn(0f, 12f) else 0f
                    mainHandler.post {
                        val curr = _voiceState.value
                        if (curr is VoiceState.Listening) {
                            _voiceState.value = curr.copy(rmsDb = rms)
                        }
                    }
                    val now = System.currentTimeMillis()
                    if (peak > 900) {
                        speechDetected = true
                        lastSoundMs = now
                    }
                    val elapsed = now - startedMs
                    if (!pushToTalkHeld) {
                        if (speechDetected && now - lastSoundMs > 1200L && elapsed > 1400L) break
                        if (elapsed > 6000L) break
                    } else if (elapsed > 15_000L) {
                        pushToTalkHeld = false
                        break
                    }
                } else {
                    break
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "AudioRecord capture error", e)
            return null
        } finally {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }

        val pcmBytes = pcmOut.toByteArray()
        if (pcmBytes.size < sampleRate / 2) return null
        return wrapPcmInWav(pcmBytes, sampleRate)
    }

    private fun coroutineIsActive(): Boolean =
        audioFallbackJob?.isActive == true

    private fun computePeakAmplitude(buf: ByteArray, length: Int): Int {
        var peak = 0
        var i = 0
        while (i + 1 < length) {
            val lo = buf[i].toInt() and 0xFF
            val hi = buf[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val mag = abs(sample)
            if (mag > peak) peak = mag
            i += 2
        }
        return peak
    }

    private fun wrapPcmInWav(pcm: ByteArray, sampleRate: Int): ByteArray {
        val totalDataLen = pcm.size + 36
        val byteRate = sampleRate * 2
        val header = ByteArray(44)
        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte(); header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        header[4] = (totalDataLen and 0xff).toByte()
        header[5] = ((totalDataLen shr 8) and 0xff).toByte()
        header[6] = ((totalDataLen shr 16) and 0xff).toByte()
        header[7] = ((totalDataLen shr 24) and 0xff).toByte()
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte(); header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte(); header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0
        header[20] = 1; header[21] = 0
        header[22] = 1; header[23] = 0
        header[24] = (sampleRate and 0xff).toByte()
        header[25] = ((sampleRate shr 8) and 0xff).toByte()
        header[26] = ((sampleRate shr 16) and 0xff).toByte()
        header[27] = ((sampleRate shr 24) and 0xff).toByte()
        header[28] = (byteRate and 0xff).toByte()
        header[29] = ((byteRate shr 8) and 0xff).toByte()
        header[30] = ((byteRate shr 16) and 0xff).toByte()
        header[31] = ((byteRate shr 24) and 0xff).toByte()
        header[32] = 2; header[33] = 0
        header[34] = 16; header[35] = 0
        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte(); header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        header[40] = (pcm.size and 0xff).toByte()
        header[41] = ((pcm.size shr 8) and 0xff).toByte()
        header[42] = ((pcm.size shr 16) and 0xff).toByte()
        header[43] = ((pcm.size shr 24) and 0xff).toByte()
        return header + pcm
    }

    fun stopListening() {
        mainHandler.post {
            val rescued = latestPartial.trim()
            val callback = activeResultCallback
            stopInternal()
            if (rescued.isNotEmpty() && callback != null) {
                latestPartial = ""
                activeResultCallback = null
                _voiceState.value = VoiceState.Result(rescued)
                callback(rescued)
            } else if (_voiceState.value is VoiceState.Listening) {
                _voiceState.value = VoiceState.Idle
            }
        }
    }

    fun clearState() {
        _voiceState.value = VoiceState.Idle
    }

    private fun destroyRecognizerOnly() {
        try {
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
    }

    private fun stopInternal() {
        pushToTalkHeld = false
        mainHandler.removeCallbacksAndMessages(null)
        isStartingSession = false
        audioFallbackJob?.cancel()
        audioFallbackJob = null
        destroyRecognizerOnly()
    }

    companion object {
        private const val TAG = "VoiceInputManager"
    }
}
