package com.peaks.tracker.data.util

/**
 * Locale-tolerant number parsing for user-typed fields.
 *
 * Persian/Arabic keyboards produce digits like ۳۵٫۷۲ and a fa-locale
 * `String.format("%.6f", …)` produces the same, which `toDoubleOrNull()`
 * rejects — that silently broke the distance tool in Persian. Normalize
 * Eastern Arabic (۰-۹) and Arabic-Indic (٠-٩) digits, the Arabic decimal
 * separator (٫) and thousands separator (٬), and the Persian decimal
 * slash style (۳۵/۷) is intentionally NOT guessed: slash is ambiguous.
 */
object NumberParsing {

    fun normalizeDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input.trim()) {
            when (ch) {
                in '۰'..'۹' -> sb.append('0' + (ch - '۰'))
                in '٠'..'٩' -> sb.append('0' + (ch - '٠'))
                '٫' -> sb.append('.')          // Arabic decimal separator
                '٬', '٭' -> Unit               // thousands separators: drop
                '−', '–' -> sb.append('-')     // minus variants
                ',' -> sb.append('.')          // decimal comma typed on some keyboards
                ' ' -> Unit
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun parseDoubleOrNull(input: String?): Double? {
        if (input.isNullOrBlank()) return null
        return normalizeDigits(input).toDoubleOrNull()
    }
}
