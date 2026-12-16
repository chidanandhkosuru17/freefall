package com.example.agent

data class WakeMatchResult(
    val matched: Boolean,
    val inlineCommand: String = ""
)

object WakePhraseMatcher {

    fun match(transcript: String, configuredPhrase: String): WakeMatchResult {
        val normTranscript = normalize(transcript)
        if (normTranscript.isEmpty()) return WakeMatchResult(false)

        val candidates = buildVariants(configuredPhrase)
        for (phrase in candidates) {
            val idx = findPhraseWordBoundaryIndex(normTranscript, phrase)
            if (idx >= 0) {
                val after = normTranscript.substring(idx + phrase.length).trim()
                return WakeMatchResult(matched = true, inlineCommand = after)
            }
        }
        return WakeMatchResult(false)
    }

    private fun buildVariants(configuredPhrase: String): List<String> {
        val base = normalize(configuredPhrase).ifEmpty { "jarvis" }
        val variants = linkedSetOf<String>()
        if (base == "jarvis" || base == "hey jarvis") {
            variants.add("hey jarvis")
            variants.add("okay jarvis")
            variants.add("ok jarvis")
            variants.add("hi jarvis")
            variants.add("jarvis")
            variants.add("hey jar vis")
            variants.add("jar vis")
        } else {
            variants.add(base)
            if (!base.startsWith("hey ")) {
                variants.add("hey $base")
            }
            if ("freefall" in base) {
                variants.add(base.replace("freefall", "free fall"))
            }
            if ("free fall" in base) {
                variants.add(base.replace("free fall", "freefall"))
            }
        }
        return variants.toList()
    }

    private fun findPhraseWordBoundaryIndex(text: String, phrase: String): Int {
        if (phrase.isEmpty()) return -1
        var searchFrom = 0
        while (searchFrom <= text.length - phrase.length) {
            val idx = text.indexOf(phrase, searchFrom)
            if (idx < 0) return -1
            val startOk = idx == 0 || text[idx - 1] == ' '
            val endPos = idx + phrase.length
            val endOk = endPos == text.length || text[endPos] == ' '
            if (startOk && endOk) return idx
            searchFrom = idx + 1
        }
        return -1
    }

    private fun normalize(raw: String): String {
        return raw.lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
