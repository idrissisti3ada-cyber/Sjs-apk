package com.example.engine

import com.example.model.CodeMode

/**
 * Stateless code extraction and cleaning engine.
 * Zero copied-code history is stored anywhere.
 */
object CodeExtractor {
    private val URL_REGEX = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
    private val TIMESTAMP_REGEX = Regex("""\b\d{1,2}:\d{2}(?::\d{2})?\b""")
    private val LIST_PREFIX_REGEX = Regex("""^\s*\d{1,3}[.)\-:]+\s*""")

    // Prose word separators (2+ consecutive letters in Latin/Arabic/Cyrillic scripts)
    private val MYCODE_PROSE_SEPARATOR_REGEX = Regex("""[\p{L}]{2,}""")

    // TitleCase / lowercase prose words (e.g., "Code", "Your", "Garena", "from", "here")
    private val GARENA_PROSE_WORD_REGEX = Regex("""\b[A-Za-z][a-z]{1,}\b|\b[a-z]{2,}\b|[\u0600-\u06FF]+""")
    private val NOISE_PUNCT_REGEX = Regex("""[.;#(',"\[\]{}<>!@$%^&*_+=|\\/?~`:\-\u200B-\u200D\uFEFF]+""")

    fun extract(rawText: String, mode: CodeMode): List<String> {
        if (rawText.isBlank()) return emptyList()
        return when (mode) {
            CodeMode.MYCODE_G7F -> extractNumericCodes(rawText)
            CodeMode.GARENA_CODE -> extractGarenaCodes(rawText)
        }
    }

    private fun preprocessLines(rawText: String): List<String> {
        val sanitized = rawText
            .replace(URL_REGEX, "\n|\n")
            .replace(TIMESTAMP_REGEX, "\n|\n")

        return sanitized.lines().map { line ->
            line.replace(LIST_PREFIX_REGEX, "")
        }
    }

    private fun extractNumericCodes(rawText: String): List<String> {
        val results = LinkedHashSet<String>()
        val pending = StringBuilder()

        fun flushPending() {
            if (pending.length in 15..16) {
                results.add(pending.toString())
            }
            pending.setLength(0)
        }

        for (line in preprocessLines(rawText)) {
            if (line.trim() == "|") {
                flushPending()
                continue
            }

            // Split by prose words so prose separates distinct numeric codes
            val segments = line.split(MYCODE_PROSE_SEPARATOR_REGEX)
            val hadMultipleSegments = segments.size > 1

            for ((idx, seg) in segments.withIndex()) {
                val digits = buildString {
                    for (ch in seg) {
                        if (ch in '0'..'9') append(ch)
                    }
                }
                if (digits.isEmpty()) {
                    if (idx > 0 || seg.any { it.isLetter() }) {
                        flushPending()
                    }
                    continue
                }

                if (digits.length in 15..16) {
                    flushPending()
                    results.add(digits)
                } else if (digits.length > 16) {
                    flushPending()
                    // Try whitespace-separated tokens inside segment first
                    val tokenDigits = seg.trim().split(Regex("""\s+""")).map { tok ->
                        tok.filter { it in '0'..'9' }
                    }
                    var matchedToken = false
                    for (t in tokenDigits) {
                        if (t.length in 15..16) {
                            results.add(t)
                            matchedToken = true
                        }
                    }
                    if (!matchedToken) {
                        // Do not accept arbitrary oversized blob outside 15..16
                        pending.setLength(0)
                    }
                } else {
                    // 1..14 digits: accumulate across consecutive lines or separators
                    if (hadMultipleSegments && idx > 0) {
                        flushPending()
                    }
                    if (pending.length + digits.length <= 16) {
                        pending.append(digits)
                        if (pending.length in 15..16) {
                            results.add(pending.toString())
                            pending.setLength(0)
                        }
                    } else {
                        pending.setLength(0)
                        pending.append(digits)
                    }
                }
            }
        }
        flushPending()
        return results.toList()
    }

    private fun extractGarenaCodes(rawText: String): List<String> {
        val results = LinkedHashSet<String>()
        val pending = StringBuilder()

        fun isValidGarena(code: String): Boolean {
            if (code.length != 12) return false
            var hasUpper = false
            var hasDigit = false
            for (ch in code) {
                when (ch) {
                    in 'A'..'Z' -> hasUpper = true
                    in '0'..'9' -> hasDigit = true
                    else -> return false
                }
            }
            return hasUpper && hasDigit
        }

        fun flushPending() {
            if (isValidGarena(pending.toString())) {
                results.add(pending.toString())
            }
            pending.setLength(0)
        }

        for (line in preprocessLines(rawText)) {
            if (line.trim() == "|") {
                flushPending()
                continue
            }

            // Replace prose words with boundary marker so distinct codes never merge across words
            val lineWithBounds = line.replace(GARENA_PROSE_WORD_REGEX, "|")
            val segments = lineWithBounds.split('|')

            for ((idx, seg) in segments.withIndex()) {
                if (idx > 0) {
                    flushPending()
                }
                val cleaned = buildString {
                    for (ch in seg) {
                        if (ch in 'A'..'Z' || ch in '0'..'9') {
                            append(ch)
                        }
                    }
                }
                if (cleaned.isEmpty()) continue

                if (cleaned.length == 12) {
                    flushPending()
                    if (isValidGarena(cleaned)) {
                        results.add(cleaned)
                    }
                } else if (cleaned.length > 12) {
                    flushPending()
                    // Split on whitespace/punctuation tokens first so distinct codes on same line stay separate
                    val tokens = seg.trim().split(Regex("""[\s,;]+"""))
                    for (tok in tokens) {
                        val tokClean = tok.replace(NOISE_PUNCT_REGEX, "").filter {
                            it in 'A'..'Z' || it in '0'..'9'
                        }
                        if (isValidGarena(tokClean)) {
                            results.add(tokClean)
                        }
                    }
                } else {
                    // 1..11 chars: assemble multiline / segmented chunks into 12-char code
                    if (pending.length + cleaned.length <= 12) {
                        pending.append(cleaned)
                        if (pending.length == 12) {
                            if (isValidGarena(pending.toString())) {
                                results.add(pending.toString())
                            }
                            pending.setLength(0)
                        }
                    } else {
                        pending.setLength(0)
                        pending.append(cleaned)
                    }
                }
            }
        }
        flushPending()
        return results.toList()
    }
}
