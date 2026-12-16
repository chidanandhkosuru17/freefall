package com.example.agent

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.model.ContactMatch
import kotlin.math.min

object ContactsLookupHelper {

    private const val TAG = "ContactsLookup"

    private val GOAL_STOP_WORDS = setOf(
        "text", "message", "sms", "call", "dial", "phone", "send", "email", "mail",
        "whatsapp", "open", "launch", "tell", "say", "saying", "that", "this", "the",
        "to", "for", "with", "from", "and", "please", "hey", "freefall", "my", "on", "in"
    )

    fun hasContactsPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * Extracts a normalized dialable phone number if the input is a spoken/typed number
     * (e.g. "+1 (555) 234-5678", "9876543210", "911") rather than a person's name.
     */
    fun extractPhoneNumberIfLiteral(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.any { it.isLetter() }) return null
        val normalized = buildString {
            trimmed.forEachIndexed { idx, ch ->
                if (ch.isDigit()) append(ch)
                else if (ch == '+' && idx == 0) append(ch)
            }
        }
        val digitCount = normalized.count { it.isDigit() }
        return if (digitCount >= 3) normalized else null
    }

    fun findContactsMatchingGoal(context: Context, goal: String, maxResults: Int = 15): List<ContactMatch> {
        if (!hasContactsPermission(context)) return emptyList()
        val words = goal.lowercase()
            .split(Regex("[^a-z0-9@._+]+"))
            .filter { it.length >= 2 && it !in GOAL_STOP_WORDS }
            .distinct()
        if (words.isEmpty()) return emptyList()

        val matches = LinkedHashMap<String, ContactMatch>()
        try {
            // 1. Phone numbers
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                null,
                null,
                null
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext() && matches.size < maxResults) {
                    val name = cursor.getString(nameIdx)?.trim().orEmpty()
                    val num = cursor.getString(numIdx)?.trim().orEmpty()
                    if (name.isNotEmpty() && num.isNotEmpty() && matchesName(name, words)) {
                        val existing = matches[name]
                        matches[name] = ContactMatch(
                            name = name,
                            phoneNumber = existing?.phoneNumber ?: num,
                            email = existing?.email
                        )
                    }
                }
            }

            // 2. Email addresses
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Email.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Email.ADDRESS
                ),
                null,
                null,
                null
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Email.DISPLAY_NAME)
                val emailIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Email.ADDRESS)
                while (cursor.moveToNext() && matches.size < maxResults) {
                    val name = cursor.getString(nameIdx)?.trim().orEmpty()
                    val email = cursor.getString(emailIdx)?.trim().orEmpty()
                    if (email.isNotEmpty() && (matchesName(name, words) || matchesName(email, words))) {
                        val key = name.ifEmpty { email }
                        val existing = matches[key]
                        matches[key] = ContactMatch(
                            name = key,
                            phoneNumber = existing?.phoneNumber,
                            email = existing?.email ?: email
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed querying contacts", e)
        }
        return matches.values.toList()
    }

    /**
     * Resolves EITHER a literal phone number (even if unsaved) OR a matching saved contact from Contacts.
     * Returns (displayLabel, dialableNumber) or null if lookup fails.
     */
    fun resolveContactOrNumber(context: Context, recipientQuery: String): Pair<String, String>? {
        val literal = extractPhoneNumberIfLiteral(recipientQuery)
        if (literal != null) {
            val savedMatch = if (hasContactsPermission(context)) {
                resolveSavedContactPhone(context, literal)
            } else {
                null
            }
            return savedMatch ?: (literal to literal)
        }
        return resolveSavedContactPhone(context, recipientQuery)
    }

    /**
     * Resolves a saved contact phone number from the device Contacts database with fuzzy/phonetic scoring.
     * Returns (displayName, phoneNumber) or null if not found in Contacts.
     */
    fun resolveSavedContactPhone(context: Context, recipientQuery: String): Pair<String, String>? {
        if (!hasContactsPermission(context)) return null
        val query = recipientQuery.trim()
        if (query.isEmpty()) return null

        val queryLower = query.lowercase()
        val queryDigits = query.filter { it.isDigit() }
        val queryTokens = queryLower.split(Regex("\\s+")).filter { it.length >= 2 }

        var bestScore = 0
        var bestMatch: Pair<String, String>? = null

        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                ),
                null,
                null,
                null
            )?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIdx)?.trim().orEmpty()
                    val num = cursor.getString(numIdx)?.trim().orEmpty()
                    if (name.isEmpty() || num.isEmpty()) continue

                    val score = scoreContactNameMatch(name, num, queryLower, queryDigits, queryTokens)
                    if (score > bestScore) {
                        bestScore = score
                        bestMatch = name to num
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed resolving saved contact phone", e)
        }
        return bestMatch
    }

    internal fun scoreContactNameMatch(
        candidateName: String,
        candidateNumber: String,
        queryLower: String,
        queryDigits: String,
        queryTokens: List<String>
    ): Int {
        val nameLower = candidateName.lowercase()
        val numDigits = candidateNumber.filter { it.isDigit() }
        val nameParts = nameLower.split(Regex("\\s+")).filter { it.isNotEmpty() }

        return when {
            nameLower == queryLower -> 100
            queryDigits.length >= 7 && (numDigits == queryDigits || numDigits.endsWith(queryDigits.takeLast(7))) -> 95
            nameLower.startsWith("$queryLower ") || nameLower.endsWith(" $queryLower") -> 88
            nameLower.startsWith(queryLower) -> 78
            queryTokens.isNotEmpty() && queryTokens.all { tok ->
                nameParts.any { part -> part == tok || part.startsWith(tok) }
            } -> 72
            nameLower.contains(queryLower) -> 60
            // Fuzzy edit-distance match on single/first names (handles speech typos like Jon/John, Sara/Sarah)
            queryLower.length >= 3 && nameParts.any { part ->
                part.length >= 3 && levenshtein(part, queryLower) <= 1
            } -> 52
            else -> 0
        }
    }

    fun resolvePhoneByNameOrNumber(context: Context, query: String): String? =
        resolveContactOrNumber(context, query)?.second

    fun resolveEmailByNameOrAddress(context: Context, query: String): String? {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return null
        if ("@" in trimmed && "." in trimmed) return trimmed
        if (!hasContactsPermission(context)) return null
        return findContactsMatchingGoal(context, trimmed, maxResults = 5)
            .firstOrNull { !it.email.isNullOrBlank() }
            ?.email
    }

    private fun matchesName(candidate: String, goalWords: List<String>): Boolean {
        val lower = candidate.lowercase()
        val parts = lower.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return goalWords.any { word ->
            lower.contains(word) || (word.length >= 3 && parts.any { it.length >= 3 && levenshtein(it, word) <= 1 })
        }
    }

    internal fun levenshtein(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        val prev = IntArray(b.length + 1) { it }
        val curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            curr.copyInto(prev)
        }
        return prev[b.length]
    }
}
