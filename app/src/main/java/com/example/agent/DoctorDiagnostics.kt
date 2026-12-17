package com.example.agent

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.ai.GeminiAiClient
import com.example.ai.ModelRouter
import com.example.ai.getAppCheckProviderLabel
import com.example.ai.isAppCheckReady
import com.example.data.local.SettingsRepository
import com.example.model.ConnectionTestState
import com.example.model.DoctorCheckItem
import com.example.model.DoctorFixTarget
import com.example.model.DoctorReport
import com.example.model.ModelProviderConfig
import com.example.model.ProviderType
import kotlinx.coroutines.flow.first

object DoctorDiagnostics {

    suspend fun run(
        context: Context,
        settingsRepository: SettingsRepository,
        screenCaptureManager: ScreenCaptureManager,
        modelRouter: ModelRouter,
        testLiveModel: Boolean = true
    ): DoctorReport {
        val checks = mutableListOf<DoctorCheckItem>()

        val a11yReady = FreefallAccessibilityService.instance.value != null
        val a11yInSettings = FreefallAccessibilityService.isEnabledInSystemSettings(context)
        checks += DoctorCheckItem(
            title = "Accessibility Control",
            detail = when {
                a11yReady -> "Connected (multi-window UI & touch ready)"
                a11yInSettings -> "Enabled in Settings, but Android paused binding"
                else -> "Disabled"
            },
            passed = a11yReady,
            fixInstruction = if (a11yInSettings) {
                "Settings → Accessibility → Freefall Touch & Key Agent → Toggle Off then On (or allow Unrestricted battery)"
            } else {
                "Settings → Accessibility → Installed apps → Freefall Touch & Key Agent → Turn On"
            },
            fixTarget = DoctorFixTarget.ACCESSIBILITY
        )

        val overlayReady = Settings.canDrawOverlays(context)
        checks += DoctorCheckItem(
            title = "Floating HUD Overlay",
            detail = if (overlayReady) "Granted" else "Blocked",
            passed = overlayReady,
            fixInstruction = "Settings → Apps → Special app access → Display over other apps → Freefall",
            fixTarget = DoctorFixTarget.OVERLAY
        )

        val captureReady = screenCaptureManager.isReady.value
        checks += DoctorCheckItem(
            title = "Continuous Screen Vision",
            detail = if (captureReady) "MediaProjection stream active" else "Not started (optional if Accessibility is on)",
            passed = captureReady,
            fixInstruction = "Tap Enable in Setup or Grant Screen Vision when prompted",
            fixTarget = DoctorFixTarget.SCREEN_CAPTURE
        )

        val micGranted = hasPerm(context, Manifest.permission.RECORD_AUDIO)
        checks += DoctorCheckItem(
            title = "Microphone (Voice & Wake Word)",
            detail = if (micGranted) "Granted" else "Denied",
            passed = micGranted,
            fixInstruction = "Settings → Apps → Freefall → Permissions → Microphone → Allow",
            fixTarget = DoctorFixTarget.MIC
        )

        val smsGranted = hasPerm(context, Manifest.permission.SEND_SMS)
        checks += DoctorCheckItem(
            title = "Direct SMS Dispatch",
            detail = if (smsGranted) "Granted" else "Denied",
            passed = smsGranted,
            fixInstruction = "Settings → Apps → Freefall → Permissions → SMS → Allow",
            fixTarget = DoctorFixTarget.SMS
        )

        val contactsGranted = hasPerm(context, Manifest.permission.READ_CONTACTS)
        checks += DoctorCheckItem(
            title = "Contacts Resolution",
            detail = if (contactsGranted) "Granted" else "Denied",
            passed = contactsGranted,
            fixInstruction = "Settings → Apps → Freefall → Permissions → Contacts → Allow",
            fixTarget = DoctorFixTarget.CONTACTS
        )

        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            hasPerm(context, Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }
        checks += DoctorCheckItem(
            title = "Background Notifications",
            detail = if (notifGranted) "Granted" else "Denied",
            passed = notifGranted,
            fixInstruction = "Settings → Apps → Freefall → Notifications → Allow",
            fixTarget = DoctorFixTarget.NOTIFICATIONS
        )

        val voiceCfg = settingsRepository.voiceSettings.first()
        if (voiceCfg.whisperLocalEnabled) {
            val loopbackValid = WhisperLoopbackClient.isLoopbackUrl(voiceCfg.whisperLocalUrl)
            checks += DoctorCheckItem(
                title = "Local Whisper (127.0.0.1)",
                detail = if (loopbackValid) "Strict loopback verified (${voiceCfg.whisperLocalUrl})" else "Blocked non-loopback host",
                passed = loopbackValid,
                fixInstruction = "Set Voice > Whisper Local URL strictly to http://127.0.0.1:<port>/...",
                fixTarget = DoctorFixTarget.VOICE
            )
        }

        val appCheckReady = isAppCheckReady(context)
        val appCheckProvider = getAppCheckProviderLabel(context)
        checks += DoctorCheckItem(
            title = "Built-in Gemini App Check",
            detail = if (appCheckReady) {
                "Keyless Firebase AI Logic active ($appCheckProvider)"
            } else {
                "Firebase App Check not initialized"
            },
            passed = appCheckReady,
            fixInstruction = "Open Models tab → Built-in Gemini → Refresh Token",
            fixTarget = DoctorFixTarget.MODELS
        )

        val visibleKeyNames = collectVisibleApiKeyNames(settingsRepository)
        val activeType = settingsRepository.activeProviderType.first()
        val configs = settingsRepository.providerConfigs.first()
        val activeConfig = configs[activeType] ?: ModelProviderConfig(providerType = activeType)

        val hasRequiredKey = !activeConfig.providerType.requiresApiKey ||
            !settingsRepository.readStoredApiKey(activeType).isNullOrBlank()

        checks += DoctorCheckItem(
            title = "Selected Model Key (${activeConfig.providerType.label})",
            detail = if (hasRequiredKey) {
                if (activeType == ProviderType.BUILTIN_GEMINI) {
                    "Keyless (${activeConfig.modelId}) — never expires"
                } else {
                    "Key ready for ${activeConfig.modelId}"
                }
            } else {
                "Missing API key (will auto-switch to keyless Built-in Gemini)"
            },
            passed = hasRequiredKey,
            fixInstruction = "Open Models tab → Switch to Built-in Gemini or save key",
            fixTarget = DoctorFixTarget.MODELS
        )

        var reachable: Boolean? = null
        var modelNote = if (!hasRequiredKey) "Key missing — auto-failover to keyless Built-in Gemini enabled" else "Not pinged"
        if (testLiveModel && hasRequiredKey) {
            var res = modelRouter.testConnection(activeConfig)
            if (res is ConnectionTestState.Failure &&
                activeType == ProviderType.BUILTIN_GEMINI &&
                GeminiAiClient.isAuthOrTokenExpiryMessage(res.error)
            ) {
                res = modelRouter.refreshBuiltinGeminiTokenAndTest()
            }
            when (res) {
                is ConnectionTestState.Success -> {
                    reachable = true
                    modelNote = "${res.message} (${res.latencyMs}ms)"
                }
                is ConnectionTestState.Failure -> {
                    reachable = false
                    modelNote = if (activeType != ProviderType.BUILTIN_GEMINI &&
                        ModelRouter.shouldAutoSwitchToBuiltinGemini(activeType, IllegalStateException(res.error))
                    ) {
                        "${res.error} • Will auto-switch to keyless Built-in Gemini"
                    } else {
                        res.error
                    }
                }
                else -> Unit
            }
        }

        return DoctorReport(
            checks = checks,
            visibleApiKeyNames = visibleKeyNames,
            activeModelSummary = "${activeConfig.providerType.label} : ${activeConfig.modelId}",
            activeModelReachable = reachable,
            modelReachabilityNote = modelNote
        )
    }

    fun collectVisibleApiKeyNames(settingsRepository: SettingsRepository): List<String> {
        val entries = mutableListOf("FIREBASE_GEMINI_AI_LOGIC: configured (no user key needed)")
        ProviderType.entries
            .filter { it.requiresApiKey }
            .forEach { provider ->
                val envName = when (provider) {
                    ProviderType.OPENAI -> "OPENAI_API_KEY"
                    ProviderType.ANTHROPIC -> "ANTHROPIC_API_KEY"
                    ProviderType.OPENROUTER -> "OPENROUTER_API_KEY"
                    ProviderType.CUSTOM_GEMINI -> "GEMINI_API_KEY"
                    else -> "${provider.name}_API_KEY"
                }
                val isPresent = !settingsRepository.readStoredApiKey(provider).isNullOrBlank()
                entries += "$envName: ${if (isPresent) "available" else "not set"}"
            }
        return entries
    }

    private fun hasPerm(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
}
