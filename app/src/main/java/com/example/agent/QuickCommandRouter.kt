package com.example.agent

import com.example.model.AgentAction
import com.example.model.AgentActionType
import com.example.model.InstalledAppInfo

object QuickCommandRouter {

    private val MULTI_STEP_MARKERS = listOf(
        " and then ", " then ", " and search ", " and play ", " and type ",
        " and tap ", " and click ", " and scroll ", " after that "
    )

    private val CALL_PREFIX_REGEX = Regex(
        "^(?:please\\s+|hey\\s+jarvis\\s+|jarvis\\s+)?(?:call|dial|phone|ring)\\s+(?:to\\s+)?(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val MSG_WITH_SEPARATOR_REGEX = Regex(
        "^(?:please\\s+|hey\\s+jarvis\\s+|jarvis\\s+)?(?:send\\s+(?:a\\s+|an\\s+)?(?:text\\s+)?(?:message|sms|msg)\\s+(?:to\\s+)?|(?:message|text|sms)\\s+(?:to\\s+)?)(.+?)\\s+(?:saying|say|that|:|,|-)\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val MSG_WITHOUT_SEPARATOR_REGEX = Regex(
        "^(?:please\\s+|hey\\s+jarvis\\s+|jarvis\\s+)?(?:send\\s+(?:a\\s+|an\\s+)?(?:text\\s+)?(?:message|sms|msg)\\s+(?:to\\s+)?|(?:message|text|sms)\\s+(?:to\\s+)?)(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val OPEN_APP_REGEX = Regex(
        "^(?:please\\s+|hey\\s+jarvis\\s+|jarvis\\s+)?(?:open|launch|start)\\s+(.+)$",
        RegexOption.IGNORE_CASE
    )

    private val PHONE_AND_BODY_REGEX = Regex(
        "^([+0-9][0-9\\-\\s()]{2,16})\\s+(.+)$"
    )

    private val SETTINGS_KEYWORDS = mapOf(
        "wifi" to "wifi",
        "wi-fi" to "wifi",
        "bluetooth" to "bluetooth",
        "internet" to "internet",
        "mobile data" to "internet",
        "volume" to "volume",
        "sound" to "sound",
        "display" to "display",
        "brightness" to "display",
        "battery" to "battery",
        "location" to "location",
        "accessibility" to "accessibility"
    )

    private val DEVICE_ACTION_WORDS = setOf(
        "open", "launch", "start", "tap", "click", "press", "scroll", "swipe",
        "back", "home", "recents", "notification", "notifications", "call", "dial",
        "phone", "ring", "text", "sms", "message", "msg", "whatsapp", "email",
        "mail", "settings", "wifi", "wi-fi", "bluetooth", "volume", "brightness",
        "screen", "camera", "alarm", "app", "type"
    )

    private val CONVERSATIONAL_PREFIXES = listOf(
        "what ", "what's ", "whats ", "who ", "who's ", "whos ", "why ", "when ",
        "where ", "how ", "explain ", "define ", "tell me ", "summarize ", "translate ",
        "calculate ", "convert ", "write ", "draft ", "generate ", "give me ", "list ",
        "compare ", "can you ", "could you ", "do you ", "is ", "are ", "was ",
        "were ", "hi", "hello", "hey ", "good morning", "good evening", "good afternoon",
        "thanks", "thank you"
    )

    fun tryParseDirectAction(
        rawGoal: String,
        installedApps: List<InstalledAppInfo> = emptyList(),
        contactResolver: ((String) -> Pair<String, String>?)? = null
    ): AgentAction? {
        val goal = rawGoal.trim()
        if (goal.isEmpty()) return null
        val lower = goal.lowercase()
        if (MULTI_STEP_MARKERS.any { it in lower }) return null

        // 1. Direct message / SMS ("send message to Mom saying hello", "text Rahul I'm outside")
        if ("email" !in lower && "mail" !in lower) {
            MSG_WITH_SEPARATOR_REGEX.matchEntire(goal)?.let { match ->
                val rawRecipient = match.groupValues[1].trim()
                val rawBody = match.groupValues[2].trim()
                val isWhatsApp = rawRecipient.contains("whatsapp", ignoreCase = true) ||
                    lower.contains("on whatsapp") || lower.contains("via whatsapp")
                val cleanedRecipient = rawRecipient
                    .replace(Regex("\\b(?:on|via)\\s+whatsapp\\b", RegexOption.IGNORE_CASE), "")
                    .trim()
                if (cleanedRecipient.isNotEmpty() && rawBody.isNotEmpty()) {
                    return if (isWhatsApp) {
                        AgentAction(
                            action = AgentActionType.OPEN_WHATSAPP,
                            recipient = cleanedRecipient,
                            body = rawBody,
                            targetLabel = "WhatsApp $cleanedRecipient",
                            reasoning = "Opening WhatsApp chat with $cleanedRecipient"
                        )
                    } else {
                        AgentAction(
                            action = AgentActionType.SEND_SMS,
                            recipient = cleanedRecipient,
                            body = rawBody,
                            targetLabel = "SMS $cleanedRecipient",
                            reasoning = "Sending message to $cleanedRecipient"
                        )
                    }
                }
            }

            if ("whatsapp" !in lower) {
                MSG_WITHOUT_SEPARATOR_REGEX.matchEntire(goal)?.let { match ->
                    val rest = match.groupValues[1].trim()
                    val split = splitRecipientAndBody(rest, contactResolver)
                    if (split != null && split.first.isNotEmpty() && split.second.isNotEmpty()) {
                        return AgentAction(
                            action = AgentActionType.SEND_SMS,
                            recipient = split.first,
                            body = split.second,
                            targetLabel = "SMS ${split.first}",
                            reasoning = "Sending message to ${split.first}"
                        )
                    }
                }
            }
        }

        // 2. Direct call ("call Mom", "call to Rahul", "dial +15551234567")
        CALL_PREFIX_REGEX.matchEntire(goal)?.let { match ->
            val recipient = match.groupValues[1]
                .replace(Regex("\\b(?:please|now)\\b", RegexOption.IGNORE_CASE), "")
                .trim()
            if (recipient.isNotEmpty() && !"back" .equals(recipient, ignoreCase = true)) {
                return AgentAction(
                    action = AgentActionType.CALL_CONTACT,
                    recipient = recipient,
                    targetLabel = "Call $recipient",
                    reasoning = "Calling $recipient directly"
                )
            }
        }

        // 3. Direct settings panel or simple app launch ("open Spotify", "open wifi settings")
        OPEN_APP_REGEX.matchEntire(goal)?.let { match ->
            val target = match.groupValues[1].trim()
            val targetLower = target.lowercase()
            if (targetLower.contains("settings") || targetLower in SETTINGS_KEYWORDS) {
                val settingKey = SETTINGS_KEYWORDS.entries
                    .firstOrNull { (k, _) -> k in targetLower }
                    ?.value ?: "main"
                return AgentAction(
                    action = AgentActionType.OPEN_SETTINGS_PANEL,
                    settingsTarget = settingKey,
                    targetLabel = "Settings ($settingKey)",
                    reasoning = "Opening $settingKey settings"
                )
            }
            if (!targetLower.contains(" and ") && !targetLower.contains(" to ")) {
                val matchedApp = PhoneActionExecutor.findBestMatchingApp(installedApps, target)
                if (matchedApp != null) {
                    return AgentAction(
                        action = AgentActionType.LAUNCH_APP,
                        targetPackage = matchedApp.packageName,
                        targetLabel = matchedApp.label,
                        reasoning = "Opening ${matchedApp.label}"
                    )
                }
            }
        }

        return null
    }

    fun isConversationalQuestion(rawGoal: String): Boolean {
        val goal = rawGoal.trim()
        if (goal.isEmpty()) return false
        val lower = goal.lowercase()
        val words = lower.split(Regex("[^a-z0-9-]+")).filter { it.isNotEmpty() }
        if (words.any { it in DEVICE_ACTION_WORDS }) {
            // Allow questions like "what is the screen time..." or "explain how bluetooth works" if explicitly informational
            val pureQuestionLead = lower.startsWith("what ") || lower.startsWith("what's ") ||
                lower.startsWith("why ") || lower.startsWith("how ") ||
                lower.startsWith("explain ") || lower.startsWith("who ")
            if (!pureQuestionLead) return false
            if (words.any { it in setOf("open", "launch", "call", "dial", "send", "message", "sms", "text", "tap", "click") }) {
                return false
            }
            return true
        }
        if (goal.endsWith("?")) return true
        return CONVERSATIONAL_PREFIXES.any { lower == it.trim() || lower.startsWith(it) }
    }

    private fun splitRecipientAndBody(
        rest: String,
        contactResolver: ((String) -> Pair<String, String>?)?
    ): Pair<String, String>? {
        PHONE_AND_BODY_REGEX.matchEntire(rest)?.let { numMatch ->
            val rawNum = numMatch.groupValues[1].trim()
            val body = numMatch.groupValues[2].trim()
            if (ContactsLookupHelper.extractPhoneNumberIfLiteral(rawNum) != null && body.isNotEmpty()) {
                return rawNum to body
            }
        }

        val tokens = rest.split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.size < 2) return null

        if (contactResolver != null) {
            val maxPrefix = minOf(3, tokens.size - 1)
            for (len in maxPrefix downTo 1) {
                val candidateName = tokens.take(len).joinToString(" ")
                if (contactResolver(candidateName) != null) {
                    val body = tokens.drop(len).joinToString(" ").trim()
                    if (body.isNotEmpty()) return candidateName to body
                }
            }
        }

        val firstToken = tokens.first()
        val body = tokens.drop(1).joinToString(" ").trim()
        return if (firstToken.isNotEmpty() && body.isNotEmpty()) firstToken to body else null
    }
}
