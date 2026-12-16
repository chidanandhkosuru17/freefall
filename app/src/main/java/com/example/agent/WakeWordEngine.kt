package com.example.agent

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.model.WakeWordState
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class WakeWordEngine(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null

    private var desiredEnabled = false
    private var pausedForAgent = false
    private var configuredPhrase = "JARVIS"
    private var chimeEnabled = true
    private var onWakeCallback: ((String) -> Unit)? = null

    private var pendingPartialWakeMatch: WakeMatchResult? = null
    private val finalizePartialRunnable = Runnable {
        val pending = pendingPartialWakeMatch
        if (pending != null && pending.matched && desiredEnabled && !pausedForAgent) {
            pendingPartialWakeMatch = null
            dispatchWakeTrigger(pending.inlineCommand)
        }
    }

    private val restartRunnable = Runnable {
        if (desiredEnabled && !pausedForAgent) {
            startListeningWindow()
        }
    }

    private val _state = MutableStateFlow<WakeWordState>(WakeWordState.Disabled)
    val state: StateFlow<WakeWordState> = _state.asStateFlow()

    fun configure(
        enabled: Boolean,
        wakePhrase: String,
        chime: Boolean,
        onWakeDetected: (String) -> Unit
    ) {
        mainHandler.post {
            configuredPhrase = wakePhrase.trim().ifEmpty { "JARVIS" }
            chimeEnabled = chime
            onWakeCallback = onWakeDetected
            desiredEnabled = enabled

            if (!enabled) {
                pausedForAgent = false
                teardownRecognizer()
                _state.value = WakeWordState.Disabled
                return@post
            }

            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                teardownRecognizer()
                _state.value = WakeWordState.Error("Microphone permission required for wake word.")
                return@post
            }

            if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                teardownRecognizer()
                _state.value = WakeWordState.Error("Speech recognition service unavailable on device.")
                return@post
            }

            if (!pausedForAgent) {
                _state.value = WakeWordState.Armed(configuredPhrase)
                startListeningWindow()
            }
        }
    }

    fun pauseForAgent() {
        mainHandler.post {
            if (!desiredEnabled) return@post
            pausedForAgent = true
            mainHandler.removeCallbacks(restartRunnable)
            mainHandler.removeCallbacks(finalizePartialRunnable)
            pendingPartialWakeMatch = null
            teardownRecognizer()
            _state.value = WakeWordState.PausedForAgent
        }
    }

    fun resumeAfterAgent() {
        mainHandler.post {
            if (!desiredEnabled) return@post
            pausedForAgent = false
            _state.value = WakeWordState.Armed(configuredPhrase)
            scheduleRestart(550L)
        }
    }

    fun stop() {
        mainHandler.post {
            desiredEnabled = false
            pausedForAgent = false
            teardownRecognizer()
            _state.value = WakeWordState.Disabled
        }
    }

    private fun startListeningWindow() {
        if (!desiredEnabled || pausedForAgent) return
        teardownRecognizer()

        try {
            val sr = SpeechRecognizer.createSpeechRecognizer(context.applicationContext)
            recognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (desiredEnabled && !pausedForAgent) {
                        _state.value = WakeWordState.Armed(configuredPhrase)
                    }
                }

                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}

                override fun onError(error: Int) {
                    mainHandler.removeCallbacks(finalizePartialRunnable)
                    val pending = pendingPartialWakeMatch
                    pendingPartialWakeMatch = null

                    // If we already caught the wake phrase in partial results before timeout, trigger it!
                    if (pending != null && pending.matched && desiredEnabled && !pausedForAgent) {
                        dispatchWakeTrigger(pending.inlineCommand)
                        return
                    }

                    if (!desiredEnabled || pausedForAgent) return

                    val backoffMs = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 350L
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 1300L
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                            _state.value = WakeWordState.Error("Microphone permission denied.")
                            desiredEnabled = false
                            return
                        }
                        else -> 1200L
                    }
                    scheduleRestart(backoffMs)
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (!desiredEnabled || pausedForAgent) return
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (partial.isEmpty()) return

                    _state.value = WakeWordState.Armed(configuredPhrase, partial.takeLast(60))
                    val match = WakePhraseMatcher.match(partial, configuredPhrase)
                    if (match.matched) {
                        pendingPartialWakeMatch = match
                        mainHandler.removeCallbacks(finalizePartialRunnable)
                        // Give user 1.25s to finish an inline command before firing wake-only follow-up
                        mainHandler.postDelayed(finalizePartialRunnable, 1250L)
                    }
                }

                override fun onResults(results: Bundle?) {
                    mainHandler.removeCallbacks(finalizePartialRunnable)
                    pendingPartialWakeMatch = null
                    if (!desiredEnabled || pausedForAgent) return

                    val best = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()

                    val match = WakePhraseMatcher.match(best, configuredPhrase)
                    if (match.matched) {
                        dispatchWakeTrigger(match.inlineCommand)
                    } else {
                        scheduleRestart(350L)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            sr.startListening(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Wake listener window failed", e)
            scheduleRestart(1500L)
        }
    }

    private fun dispatchWakeTrigger(inlineCommand: String) {
        pausedForAgent = true
        teardownRecognizer()
        _state.value = WakeWordState.Triggered(inlineCommand)
        if (chimeEnabled) {
            playWakeChime()
        }
        onWakeCallback?.invoke(inlineCommand)
    }

    private fun playWakeChime() {
        runCatching {
            val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 85)
            tone.startTone(ToneGenerator.TONE_PROP_ACK, 150)
            mainHandler.postDelayed({ runCatching { tone.release() } }, 250L)
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (desiredEnabled && !pausedForAgent) {
            mainHandler.postDelayed(restartRunnable, delayMs)
        }
    }

    private fun teardownRecognizer() {
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.removeCallbacks(finalizePartialRunnable)
        pendingPartialWakeMatch = null
        try {
            recognizer?.destroy()
        } catch (_: Exception) {
        }
        recognizer = null
    }

    companion object {
        private const val TAG = "WakeWordEngine"
    }
}
