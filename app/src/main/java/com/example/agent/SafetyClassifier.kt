package com.example.agent

import com.example.model.AgentAction
import com.example.model.AgentActionType
import com.example.model.RiskCategory
import com.example.model.SafetyGateDecision
import com.example.model.SafetyPolicyConfig
import com.example.model.UiNodeSummary
import kotlin.math.hypot

object SafetyClassifier {

    private val sendKeywords = listOf(
        "send", "post", "reply", "submit", "publish", "tweet", "forward", "broadcast"
    )

    private val deleteKeywords = listOf(
        "delete", "remove", "trash", "erase", "uninstall", "clear all", "discard",
        "wipe", "factory reset", "deactivate", "close account"
    )

    private val purchaseKeywords = listOf(
        "pay", "buy", "purchase", "checkout", "place order", "confirm order",
        "subscribe", "transfer", "donate", "tip"
    )

    private val settingsKeywords = listOf(
        "factory reset", "device admin", "erase all data", "reset options",
        "password", "biometric", "fingerprint"
    )

    fun evaluate(
        action: AgentAction,
        activePackage: String,
        uiNodes: List<UiNodeSummary>,
        policy: SafetyPolicyConfig,
        scopedTargetPackage: String?
    ): SafetyGateDecision {
        // Non-mutating navigation & wait actions don't require confirmation
        if (action.action in setOf(
                AgentActionType.WAIT,
                AgentActionType.DONE,
                AgentActionType.FAIL,
                AgentActionType.BACK,
                AgentActionType.HOME,
                AgentActionType.RECENTS,
                AgentActionType.NOTIFICATIONS,
                AgentActionType.QUICK_SETTINGS,
                AgentActionType.OPEN_SETTINGS_PANEL,
                AgentActionType.OPEN_URL
            )
        ) {
            return SafetyGateDecision(false, RiskCategory.NONE, "Safe navigation action")
        }

        // 1. Check Scoped App Isolation
        if (policy.scopedModeEnabled) {
            val allowed = buildSet {
                addAll(policy.allowedPackages)
                if (!scopedTargetPackage.isNullOrBlank()) add(scopedTargetPackage)
                add("com.example")
                add("com.aistudio.freefall.vqkrmx")
            }
            val effectiveTargetPkg = if (action.action == AgentActionType.LAUNCH_APP) {
                action.targetPackage.orEmpty()
            } else {
                activePackage
            }
            if (effectiveTargetPkg.isNotBlank() && effectiveTargetPkg !in allowed) {
                return SafetyGateDecision(
                    requiresConfirmation = true,
                    category = RiskCategory.OUT_OF_SCOPE_APP,
                    reason = "Scoped Mode active: '$effectiveTargetPkg' is outside your allowed app list."
                )
            }
        }

        val nearestNodeText = findNearestNodeLabel(action, uiNodes)
        val combinedSignal = buildString {
            append(action.targetLabel.orEmpty()).append(' ')
            append(action.text.orEmpty()).append(' ')
            append(action.reasoning).append(' ')
            append(nearestNodeText)
        }.lowercase()

        // 2. Code-enforced Financial / Payment check
        if (policy.requireConfirmPurchase && matchesAny(combinedSignal, purchaseKeywords)) {
            return SafetyGateDecision(
                requiresConfirmation = true,
                category = RiskCategory.FINANCIAL_TRANSACTION,
                reason = "Blocked by Safety Gate: potential payment or purchase action (${action.targetLabel ?: nearestNodeText})."
            )
        }

        // 3. Code-enforced Delete / Erase check
        if (policy.requireConfirmDelete && matchesAny(combinedSignal, deleteKeywords)) {
            return SafetyGateDecision(
                requiresConfirmation = true,
                category = RiskCategory.DELETE_DATA,
                reason = "Blocked by Safety Gate: potential deletion or destructive action (${action.targetLabel ?: nearestNodeText})."
            )
        }

        // 4. Code-enforced Send / Submit check (if user toggled it ON; direct CALL_CONTACT never pauses here)
        if (policy.requireConfirmSend &&
            action.action != AgentActionType.CALL_CONTACT &&
            (action.action in setOf(
                AgentActionType.SEND_SMS,
                AgentActionType.SEND_EMAIL,
                AgentActionType.SEND_SMS_DRAFT
            ) ||
                matchesAny(combinedSignal, sendKeywords) ||
                action.isSensitiveHint)
        ) {
            return SafetyGateDecision(
                requiresConfirmation = true,
                category = RiskCategory.SEND_COMMUNICATION,
                reason = "Blocked by Safety Gate: outbound message or submission (${action.targetLabel ?: nearestNodeText})."
            )
        }

        // 5. Code-enforced Sensitive System Settings check (if user toggled it ON)
        if (policy.requireConfirmSettings &&
            (activePackage == "com.android.settings" && matchesAny(combinedSignal, settingsKeywords))
        ) {
            return SafetyGateDecision(
                requiresConfirmation = true,
                category = RiskCategory.SYSTEM_SETTINGS,
                reason = "Blocked by Safety Gate: sensitive security or reset setting."
            )
        }

        return SafetyGateDecision(false, RiskCategory.NONE, "Passed local Safety Gate checks")
    }

    private fun findNearestNodeLabel(action: AgentAction, nodes: List<UiNodeSummary>): String {
        val x = action.xNorm ?: return ""
        val y = action.yNorm ?: return ""
        val nearest = nodes.minByOrNull { node ->
            hypot((node.centerXNorm - x).toDouble(), (node.centerYNorm - y).toDouble())
        } ?: return ""
        val dist = hypot((nearest.centerXNorm - x).toDouble(), (nearest.centerYNorm - y).toDouble())
        return if (dist <= 0.14) {
            "${nearest.text} ${nearest.contentDescription} ${nearest.viewId}".trim()
        } else {
            ""
        }
    }

    private fun matchesAny(haystack: String, keywords: List<String>): Boolean {
        return keywords.any { kw ->
            Regex("\\b${Regex.escape(kw)}\\b").containsMatchIn(haystack) ||
                (kw.contains(' ') && haystack.contains(kw))
        }
    }
}
