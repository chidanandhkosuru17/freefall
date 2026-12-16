package com.example

import com.example.agent.ContactsLookupHelper
import com.example.agent.PhoneActionExecutor
import com.example.agent.SafetyClassifier
import com.example.agent.ScreenCaptureManager
import com.example.agent.WakePhraseMatcher
import com.example.agent.WhisperLoopbackClient
import com.example.ai.AgentPromptBuilder
import com.example.model.AgentAction
import com.example.model.AgentActionType
import com.example.model.AgentMode
import com.example.model.AgentStatus
import com.example.model.HudStage
import com.example.model.InstalledAppInfo
import com.example.model.RiskCategory
import com.example.model.SafetyPolicyConfig
import com.example.model.UiNodeSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FreefallSafetyAndPromptTest {

    @Test
    fun safetyClassifierBlocksSendRegardlessOfModelHint() {
        val action = AgentAction(
            action = AgentActionType.TAP,
            xNorm = 0.85f,
            yNorm = 0.85f,
            targetLabel = "Send Message",
            reasoning = "Submit message",
            isSensitiveHint = false
        )
        val decision = SafetyClassifier.evaluate(
            action = action,
            activePackage = "com.google.android.apps.messaging",
            uiNodes = emptyList(),
            policy = SafetyPolicyConfig(requireConfirmSend = true),
            scopedTargetPackage = null
        )
        assertTrue(decision.requiresConfirmation)
        assertEquals(RiskCategory.SEND_COMMUNICATION, decision.category)
        assertTrue(AgentActionType.CALL_CONTACT.isDirectIntentAction)
        assertTrue(AgentActionType.OPEN_WHATSAPP.isDirectIntentAction)
        assertTrue(AgentActionType.SEND_SMS.isDirectIntentAction)
        assertTrue(AgentActionType.SEND_EMAIL.isDirectIntentAction)
    }

    @Test
    fun directSmsRespectsFullDeviceDefaultAndConfirmSendToggle() {
        val smsAction = AgentAction(
            action = AgentActionType.SEND_SMS,
            recipient = "Mom",
            body = "On my way",
            targetLabel = "Send SMS to Mom",
            reasoning = "Send direct SMS"
        )
        val defaultPolicyDecision = SafetyClassifier.evaluate(
            action = smsAction,
            activePackage = "com.example",
            uiNodes = emptyList(),
            policy = SafetyPolicyConfig(),
            scopedTargetPackage = null
        )
        assertFalse(defaultPolicyDecision.requiresConfirmation)

        val strictDecision = SafetyClassifier.evaluate(
            action = smsAction,
            activePackage = "com.example",
            uiNodes = emptyList(),
            policy = SafetyPolicyConfig(requireConfirmSend = true),
            scopedTargetPackage = null
        )
        assertTrue(strictDecision.requiresConfirmation)
        assertEquals(RiskCategory.SEND_COMMUNICATION, strictDecision.category)
    }

    @Test
    fun rankAppsForGoalPrioritizesAppsAcrossEntireAlphabet() {
        val apps = listOf(
            InstalledAppInfo("com.a.app", "Calculator"),
            InstalledAppInfo("com.b.app", "Calendar"),
            InstalledAppInfo("com.spotify.music", "Spotify"),
            InstalledAppInfo("com.whatsapp", "WhatsApp"),
            InstalledAppInfo("com.google.android.youtube", "YouTube")
        )
        val ranked = AgentPromptBuilder.rankAppsForGoal(apps, "Open YouTube and search music")
        assertEquals("com.google.android.youtube", ranked.first().packageName)
    }

    @Test
    fun safetyClassifierBlocksOutOfScopePackageWhenScoped() {
        val action = AgentAction(
            action = AgentActionType.TAP,
            xNorm = 0.5f,
            yNorm = 0.5f,
            targetLabel = "Open Item",
            reasoning = "Browse feed"
        )
        val policy = SafetyPolicyConfig(
            scopedModeEnabled = true,
            allowedPackages = setOf("com.android.settings")
        )
        val decision = SafetyClassifier.evaluate(
            action = action,
            activePackage = "com.other.app",
            uiNodes = emptyList(),
            policy = policy,
            scopedTargetPackage = "com.android.settings"
        )
        assertTrue(decision.requiresConfirmation)
        assertEquals(RiskCategory.OUT_OF_SCOPE_APP, decision.category)
    }

    @Test
    fun safetyClassifierAllowsSafeNavigationInAllowedApp() {
        val action = AgentAction(
            action = AgentActionType.TAP,
            xNorm = 0.3f,
            yNorm = 0.4f,
            targetLabel = "Network & internet",
            reasoning = "Check Wi-Fi list"
        )
        val decision = SafetyClassifier.evaluate(
            action = action,
            activePackage = "com.example.demo",
            uiNodes = listOf(
                UiNodeSummary("Network", "", "net", "TextView", true, false, false, 0.3f, 0.4f, "[0,0,10,10]")
            ),
            policy = SafetyPolicyConfig(requireConfirmSettings = true),
            scopedTargetPackage = null
        )
        assertFalse(decision.requiresConfirmation)
    }

    @Test
    fun actionTypeFromWireHandlesCaseAndUnknowns() {
        assertEquals(AgentActionType.TAP, AgentActionType.fromWire("tap"))
        assertEquals(AgentActionType.SCROLL, AgentActionType.fromWire(" SCROLL "))
        assertEquals(AgentActionType.WAIT, AgentActionType.fromWire("UNKNOWN_ACTION"))
    }

    @Test
    fun wakePhraseMatcherHandlesWakeOnlyAndInlineCommands() {
        val exactJarvis = WakePhraseMatcher.match("JARVIS!", "JARVIS")
        assertTrue(exactJarvis.matched)
        assertEquals("", exactJarvis.inlineCommand)

        val heyJarvis = WakePhraseMatcher.match("Hey Jarvis, open Spotify", "JARVIS")
        assertTrue(heyJarvis.matched)
        assertEquals("open spotify", heyJarvis.inlineCommand)

        val okJarvis = WakePhraseMatcher.match("Okay Jarvis send text to Mom", "JARVIS")
        assertTrue(okJarvis.matched)
        assertEquals("send text to mom", okJarvis.inlineCommand)

        val inlineSpaced = WakePhraseMatcher.match("hey free fall open WhatsApp", "Hey Freefall")
        assertTrue(inlineSpaced.matched)
        assertEquals("open whatsapp", inlineSpaced.inlineCommand)

        val midSentence = WakePhraseMatcher.match("Okay, hey freefall, call mom", "Hey Freefall")
        assertTrue(midSentence.matched)
        assertEquals("call mom", midSentence.inlineCommand)
    }

    @Test
    fun wakePhraseMatcherRejectsPartialWordsAndNonMatches() {
        val partialJarvis = WakePhraseMatcher.match("jarvised system update", "JARVIS")
        assertFalse(partialJarvis.matched)

        val partialWord = WakePhraseMatcher.match("they freefaller jumped", "Hey Freefall")
        assertFalse(partialWord.matched)

        val unrelated = WakePhraseMatcher.match("hello world open whatsapp", "JARVIS")
        assertFalse(unrelated.matched)
    }

    @Test
    fun extractPhoneNumberIfLiteralAcceptsNumbersAndRejectsNamesOrShortStrings() {
        assertEquals("+15552345678", ContactsLookupHelper.extractPhoneNumberIfLiteral("+1 (555) 234-5678"))
        assertEquals("9876543210", ContactsLookupHelper.extractPhoneNumberIfLiteral("9876543210"))
        assertEquals("911", ContactsLookupHelper.extractPhoneNumberIfLiteral("911"))
        assertNull(ContactsLookupHelper.extractPhoneNumberIfLiteral("John Doe"))
        assertNull(ContactsLookupHelper.extractPhoneNumberIfLiteral("12"))
    }

    @Test
    fun scoreContactNameMatchSupportsExactAndSpeechTypos() {
        val exactScore = ContactsLookupHelper.scoreContactNameMatch(
            candidateName = "John Smith",
            candidateNumber = "+15551234567",
            queryLower = "john smith",
            queryDigits = "",
            queryTokens = listOf("john", "smith")
        )
        assertEquals(100, exactScore)

        val typoScore = ContactsLookupHelper.scoreContactNameMatch(
            candidateName = "John Smith",
            candidateNumber = "+15551234567",
            queryLower = "jon",
            queryDigits = "",
            queryTokens = listOf("jon")
        )
        assertTrue(typoScore > 0)
        assertEquals(1, ContactsLookupHelper.levenshtein("jon", "john"))
    }

    @Test
    fun findBestMatchingAppHandlesSpacesAliasesAndTypos() {
        val apps = listOf(
            InstalledAppInfo("com.whatsapp", "WhatsApp"),
            InstalledAppInfo("com.twitter.android", "X"),
            InstalledAppInfo("com.android.vending", "Google Play Store"),
            InstalledAppInfo("com.spotify.music", "Spotify")
        )
        assertEquals("com.whatsapp", PhoneActionExecutor.findBestMatchingApp(apps, "whats app")?.packageName)
        assertEquals("com.twitter.android", PhoneActionExecutor.findBestMatchingApp(apps, "twitter")?.packageName)
        assertEquals("com.android.vending", PhoneActionExecutor.findBestMatchingApp(apps, "play store")?.packageName)
        assertEquals("com.spotify.music", PhoneActionExecutor.findBestMatchingApp(apps, "Spotfy")?.packageName)
    }

    @Test
    fun whisperLoopbackAllowsOnlyLoopbackHostsAndRejectsRemoteUrls() {
        assertTrue(WhisperLoopbackClient.isLoopbackUrl("http://127.0.0.1:8080/v1/audio/transcriptions"))
        assertTrue(WhisperLoopbackClient.isLoopbackUrl("http://localhost:9000/asr"))
        assertTrue(WhisperLoopbackClient.isLoopbackUrl("http://[::1]:8080/v1/audio/transcriptions"))

        assertFalse(WhisperLoopbackClient.isLoopbackUrl("https://api.openai.com/v1/audio/transcriptions"))
        assertFalse(WhisperLoopbackClient.isLoopbackUrl("http://192.168.1.42:8080/asr"))
        assertFalse(WhisperLoopbackClient.isLoopbackUrl("ftp://127.0.0.1/audio"))
        assertFalse(WhisperLoopbackClient.isLoopbackUrl(""))
    }

    @Test
    fun frameSignatureDiffAndHudStagesCoverAllSevenStatesAndFourModes() {
        assertFalse(ScreenCaptureManager.hasSignatureChanged(0b1111L, 0b1101L))
        assertTrue(ScreenCaptureManager.hasSignatureChanged(0b1111L, 0b0000L))

        assertEquals(HudStage.IDLE, AgentStatus.Idle.toHudStage())
        assertEquals(HudStage.LISTENING, AgentStatus.Listening("").toHudStage())
        assertEquals(HudStage.THINKING, AgentStatus.Observing(1, "g").toHudStage())
        assertEquals(HudStage.THINKING, AgentStatus.Thinking(1, "Gemini").toHudStage())
        assertEquals(HudStage.WORKING, AgentStatus.Acting(1, "Tap", null).toHudStage())
        assertEquals(HudStage.PAUSED, AgentStatus.Halted("Paused").toHudStage())
        assertEquals(HudStage.ERROR, AgentStatus.Error("Can't find Search").toHudStage())
        assertEquals(HudStage.DONE, AgentStatus.Completed("Done", 1).toHudStage())

        assertEquals(listOf("DRIVE", "DRY_RUN", "BACKGROUND", "GUIDE"), AgentMode.entries.map { it.name })
    }
}
