package io.github.swastikamondal24.chatsmadeeasier.core.parser

import io.github.swastikamondal24.chatsmadeeasier.core.model.ExportFormat

/** AM or PM, for 12-hour clocks. */
internal enum class Meridiem { AM, PM }

/**
 * The parts of a line that looks like a message header, before any decision
 * about what the numbers mean. `first` and `second` are the two leading date
 * numbers; whether they are day/month or month/day is decided by [FormatDetector].
 *
 * @property restStart index in the line where the text after the header begins.
 */
internal data class HeaderCandidate(
    val format: ExportFormat,
    val first: Int,
    val second: Int,
    val separator: Char,
    val year: Int,
    val yearDigits: Int,
    val hour: Int,
    val minute: Int,
    val second2: Int?,
    val meridiem: Meridiem?,
    val restStart: Int
)

/**
 * Recognises WhatsApp header shapes. It only reads the shape; it does not judge
 * whether a date is valid (see [TimestampParser]).
 *
 * Android: `23/04/26, 21:05 - Asha: Hello`
 * iOS:     `[23/04/2026, 21:05:12] Asha: Hello`
 *
 * Spaces may be ordinary spaces, no-break spaces (U+00A0) or the narrow
 * no-break space (U+202F) that recent iOS and Android versions put before
 * "AM"/"PM". Invisible direction marks (for example U+200E) may precede the header.
 * Matching tolerates these characters instead of deleting them, so message text
 * is never changed.
 */
internal object HeaderGrammar {
    private const val SP = "[ \\u00A0\\u202F]"
    private const val BIDI = "[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]*"
    private const val DATE = "(\\d{1,2})([/.\\-])(\\d{1,2})\\2(\\d{4}|\\d{2})"
    private const val TIME = "(\\d{1,2})[:.](\\d{2})(?:[:.](\\d{2}))?"

    // Hindi day periods, written as escapes so the source stays plain ASCII:
    // "purvahn" (before noon) and "aparahn" (after noon).
    private const val HINDI_AM = "\u092A\u0942\u0930\u094D\u0935\u093E\u0939\u094D\u0928"
    private const val HINDI_PM = "\u0905\u092A\u0930\u093E\u0939\u094D\u0928"

    // Latin "am"/"pm" (optionally with dots), or the Hindi day-period words.
    private const val MERIDIEM = "(?:$SP*(?:([AaPp])\\.?$SP?[Mm]\\.?|($HINDI_AM|$HINDI_PM)))?"

    private val ANDROID = Regex("^$BIDI$DATE,?$SP+$TIME$MERIDIEM$SP*[-\\u2013]$SP")
    private val IOS = Regex("^$BIDI\\[$DATE,?$SP+$TIME$MERIDIEM\\]$SP?")
    private val YEAR_FIRST = Regex("^$BIDI\\[?\\d{4}[/.\\-]\\d{1,2}[/.\\-]\\d{1,2}")

    /** Returns the header parts if [line] starts with an Android or iOS header shape. */
    fun match(line: String): HeaderCandidate? {
        val (format, m) = ANDROID.find(line)?.let { ExportFormat.ANDROID to it }
            ?: IOS.find(line)?.let { ExportFormat.IOS to it }
            ?: return null
        val g = m.groupValues
        val meridiem = when {
            g[8].isNotEmpty() -> if (g[8].equals("a", ignoreCase = true)) Meridiem.AM else Meridiem.PM
            g[9].isNotEmpty() -> if (g[9] == HINDI_AM) Meridiem.AM else Meridiem.PM
            else -> null
        }
        return HeaderCandidate(
            format = format,
            first = g[1].toInt(),
            second = g[3].toInt(),
            separator = g[2][0],
            year = g[4].toInt(),
            yearDigits = g[4].length,
            hour = g[5].toInt(),
            minute = g[6].toInt(),
            second2 = g[7].ifEmpty { null }?.toInt(),
            meridiem = meridiem,
            restStart = m.range.last + 1
        )
    }

    /** True for lines starting with a year-first date (2026-04-23), unsupported in v1. */
    fun looksYearFirst(line: String): Boolean = YEAR_FIRST.containsMatchIn(line)
}
