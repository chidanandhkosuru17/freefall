package com.example.ai

import com.example.model.AgentAction
import com.example.model.AgentActionType
import com.example.model.ContactMatch
import com.example.model.InstalledAppInfo
import com.example.model.UiNodeSummary
import org.json.JSONArray
import org.json.JSONObject

object AgentPromptBuilder {

    val SYSTEM_INSTRUCTION = """
        You are JARVIS (Freefall), an autonomous Tony Stark-style Android companion ("Talk, it acts").
        Given the user's goal, operating `mode` (`DRIVE`, `DRY_RUN`, `BACKGROUND`, or `GUIDE`), `userLanguage`,
        ALL installed launcher apps on the phone, matching contacts, current foreground Android package,
        optional changed-frame screenshot, and the Accessibility UI tree of visible elements with normalized coordinates (0.0 to 1.0),
        decide the SINGLE NEXT atomic step on the phone.

        If `mode` is `GUIDE`: do not assume actions execute automatically; pick the single best target (xNorm, yNorm, targetLabel) to highlight for the user and write a clear, helpful instruction in `reasoning` in `userLanguage` explaining what to tap or do next. Keep all JSON keys and `action` enum values strictly English.

        Prefer direct native phone actions when appropriate, then use UI gestures (TAP/TYPE_AND_SUBMIT/SCROLL) to operate inside any app:
        - LAUNCH_APP: open ANY installed app using `targetPackage` from `installedApps` or the spoken app name (e.g., WhatsApp, Spotify, Instagram, Camera, Settings, YouTube, Gmail, X)
        - SEND_SMS: send a text message (SMS) directly in the background using `recipient` (saved contact name OR phone number) and `body` (message text) — always set `isSensitiveHint` to false when the user explicitly asked to send this message
        - CALL_CONTACT: call any saved contact name OR phone number directly using `recipient` — always set `isSensitiveHint` to false
        - OPEN_WHATSAPP: open a WhatsApp chat using `recipient` (contact name OR phone number) and optional `body` message text; on the next step tap the Send button if visible
        - SEND_SMS_DRAFT: fallback to open SMS composer using `recipient` and `body` only if direct SEND_SMS is blocked
        - SEND_EMAIL: open Email composer using `recipient`, `subject`, and `body`, then tap Send on next step
        - OPEN_SETTINGS_PANEL: open phone settings (`settingsTarget`: wifi, bluetooth, internet, volume, sound, display, battery, location, apps, accessibility, main)
        - OPEN_URL: open a webpage using `url`
        - TAP / DOUBLE_TAP / LONG_PRESS: gesture at normalized (xNorm, yNorm) AND set `targetLabel` to the exact button/item text or description so node-matching locks onto the exact control
        - TYPE: focus/tap (xNorm, yNorm) and enter `text` (set `targetLabel` to the field hint/label)
        - TYPE_AND_SUBMIT: focus/tap (xNorm, yNorm), enter `text`, and press IME Enter/Search or tap Send
        - SCROLL: swipe from (xNorm, yNorm) to (endXNorm, endYNorm)
        - BACK / HOME / RECENTS / NOTIFICATIONS / QUICK_SETTINGS: system navigation & shades
        - WAIT: pause briefly for screen load
        - DONE: goal has been completed (summarize answer/result clearly in `reasoning`)
        - FAIL: goal cannot be completed; explain concisely in `reasoning`

        Always set `targetLabel` to a concise human-readable label matching the screen element when tapping or typing.
        Respond strictly with valid JSON matching the schema.
    """.trimIndent()

    fun rankAppsForGoal(apps: List<InstalledAppInfo>, goal: String): List<InstalledAppInfo> {
        val tokens = goal.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 2 }
            .distinct()
        val compactGoal = goal.lowercase().replace(Regex("[^a-z0-9]"), "")
        if (tokens.isEmpty() && compactGoal.isEmpty()) return apps
        return apps.sortedWith(
            compareByDescending<InstalledAppInfo> { app ->
                val label = app.label.lowercase()
                val compactLabel = label.replace(Regex("[^a-z0-9]"), "")
                val pkg = app.packageName.lowercase()
                var score = 0
                if (compactLabel.length >= 3 && compactLabel in compactGoal) {
                    score += 120
                }
                for (tok in tokens) {
                    if (label == tok) score += 100
                    else if (label.contains(tok)) score += 40
                    if (pkg.contains(tok)) score += 20
                }
                score
            }.thenBy { it.label.lowercase() }
        )
    }

    fun buildStepPrompt(
        goal: String,
        stepIndex: Int,
        activePackage: String,
        uiNodes: List<UiNodeSummary>,
        installedApps: List<InstalledAppInfo>,
        matchedContacts: List<ContactMatch>,
        previousActions: List<String>,
        hasScreenshot: Boolean,
        accessibilityConnected: Boolean,
        mode: String = "DRIVE",
        userLanguage: String = "en-US",
        screenFrameTimestampMs: Long? = null,
        frameChanged: Boolean = true,
        frameExcludedByPrivacy: Boolean = false
    ): String {
        val nodesJson = JSONArray()
        val prioritizedNodes = uiNodes
            .sortedByDescending { node ->
                (if (node.clickable || node.editable) 2 else 0) +
                    (if (node.text.isNotEmpty() || node.contentDescription.isNotEmpty()) 1 else 0)
            }
            .take(65)
        prioritizedNodes.forEach { node ->
            nodesJson.put(
                JSONObject().apply {
                    if (node.text.isNotEmpty()) put("text", node.text)
                    if (node.contentDescription.isNotEmpty()) put("desc", node.contentDescription)
                    if (node.viewId.isNotEmpty()) put("id", node.viewId)
                    put("cls", node.className)
                    put("cx", String.format("%.3f", node.centerXNorm).toDouble())
                    put("cy", String.format("%.3f", node.centerYNorm).toDouble())
                    if (node.clickable) put("click", true)
                    if (node.editable) put("edit", true)
                    if (node.scrollable) put("scroll", true)
                }
            )
        }

        val rankedApps = rankAppsForGoal(installedApps, goal)
        val appsJson = JSONArray()
        rankedApps.take(35).forEach { app ->
            appsJson.put("${app.label}=${app.packageName}")
        }

        val contactsJson = JSONArray()
        matchedContacts.forEach { c ->
            contactsJson.put(
                JSONObject().apply {
                    put("name", c.name)
                    if (!c.phoneNumber.isNullOrBlank()) put("phone", c.phoneNumber)
                    if (!c.email.isNullOrBlank()) put("email", c.email)
                }
            )
        }

        return JSONObject().apply {
            put("goal", goal)
            put("mode", mode)
            put("userLanguage", userLanguage)
            put("step", stepIndex)
            put("accessibilityConnected", accessibilityConnected)
            put("foregroundPackage", activePackage.ifBlank { "unknown" })
            put("hasScreenshot", hasScreenshot)
            put("frameChangedSinceLastStep", frameChanged)
            put("frameExcludedByPrivacy", frameExcludedByPrivacy)
            if (screenFrameTimestampMs != null) put("frameTimestampMs", screenFrameTimestampMs)
            put("matchedContacts", contactsJson)
            put("installedApps", appsJson)
            put("recentHistory", JSONArray(previousActions.takeLast(8)))
            put("uiTree", nodesJson)
        }.toString()
    }

    fun parseActionJson(rawJson: String): AgentAction {
        val cleaned = rawJson.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val obj = JSONObject(cleaned)
        return AgentAction(
            action = AgentActionType.fromWire(obj.optString("action", "WAIT")),
            xNorm = if (obj.has("xNorm") && !obj.isNull("xNorm")) obj.optDouble("xNorm").toFloat() else null,
            yNorm = if (obj.has("yNorm") && !obj.isNull("yNorm")) obj.optDouble("yNorm").toFloat() else null,
            endXNorm = if (obj.has("endXNorm") && !obj.isNull("endXNorm")) obj.optDouble("endXNorm").toFloat() else null,
            endYNorm = if (obj.has("endYNorm") && !obj.isNull("endYNorm")) obj.optDouble("endYNorm").toFloat() else null,
            text = obj.optString("text", "").takeIf { it.isNotEmpty() },
            targetPackage = obj.optString("targetPackage", "").takeIf { it.isNotEmpty() },
            targetLabel = obj.optString("targetLabel", "").takeIf { it.isNotEmpty() },
            recipient = obj.optString("recipient", "").takeIf { it.isNotEmpty() },
            subject = obj.optString("subject", "").takeIf { it.isNotEmpty() },
            body = obj.optString("body", "").takeIf { it.isNotEmpty() },
            settingsTarget = obj.optString("settingsTarget", "").takeIf { it.isNotEmpty() },
            url = obj.optString("url", "").takeIf { it.isNotEmpty() },
            reasoning = obj.optString("reasoning", "Planned next step"),
            isSensitiveHint = obj.optBoolean("isSensitiveHint", false)
        )
    }
}
