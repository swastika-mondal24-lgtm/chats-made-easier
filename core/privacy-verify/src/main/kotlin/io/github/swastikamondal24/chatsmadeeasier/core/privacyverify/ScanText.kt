package io.github.swastikamondal24.chatsmadeeasier.core.privacyverify

/**
 * The scanner's own normalised view of a masked message, written separately
 * from the step 5 engine's DetectionText on purpose (ADR 0011): a shared
 * normaliser would share its bugs, and a leak the first engine missed because
 * of a folding bug would then be missed here too.
 *
 * What it does differently from step 5:
 * - Invisible characters are found by Unicode category (every FORMAT
 *   character, plus a list of blank-looking fillers), not by a fixed list.
 * - Trusted aliases (positions from the masking engine's metadata) are
 *   replaced by one [SENTINEL] character, so no detector can match inside
 *   them, while their neighbours stay adjacent ("PERSON_1" in "PERSON_1 98..."
 *   cannot hide or join a digit run).
 *
 * Positions: [folded] has its own indices; [originalStart] and [originalEnd]
 * map them back to UTF-16 indices of the scanned text, which is what every
 * PrivacyFinding reports. (Kotlin and Java strings are UTF-16, so an emoji
 * outside the Basic Multilingual Plane takes two indices, like in Python 2's
 * narrow builds or a C++ std::u16string.)
 */
internal class ScanText private constructor(
    val original: String,
    val folded: String,
    private val starts: IntArray,
    private val ends: IntArray
) {
    /** Lower-cased [folded], for keyword checks. Same length, same indices. */
    val lower: String = buildString(folded.length) { for (c in folded) append(Character.toLowerCase(c)) }

    /** Cheap facts that let detectors skip texts they cannot match (most chat lines have no digit or "@"). */
    val hasDigit: Boolean = folded.any { it in '0'..'9' }
    val hasAt: Boolean = '@' in folded
    val hasDot: Boolean = '.' in folded

    fun originalStart(foldedIndex: Int): Int = if (foldedIndex >= starts.size) original.length else starts[foldedIndex]

    fun originalEnd(foldedEnd: Int): Int = if (foldedEnd <= 0) 0 else ends[foldedEnd - 1]

    override fun toString(): String = "ScanText(<${original.length} chars>)"

    companion object {
        /** A private-use character that stands for one trusted alias. Not a letter, digit or space. */
        const val SENTINEL = '\uE000'

        fun of(text: String, trusted: List<IntRange> = emptyList()): ScanText {
            val sortedTrusted = trusted.sortedBy { it.first }
            val out = StringBuilder(text.length)
            val starts = IntArray(text.length + 1)
            val ends = IntArray(text.length + 1)
            var n = 0
            var t = 0
            var i = 0
            while (i < text.length) {
                // A trusted alias becomes one sentinel covering its whole range.
                while (t < sortedTrusted.size && sortedTrusted[t].last < i) t++
                if (t < sortedTrusted.size && sortedTrusted[t].first == i) {
                    out.append(SENTINEL)
                    starts[n] = i
                    ends[n] = sortedTrusted[t].last + 1
                    n++
                    i = sortedTrusted[t].last + 1
                    t++
                    continue
                }
                val cp = text.codePointAt(i)
                val width = Character.charCount(cp)
                val folded = fold(cp)
                if (folded != DROP) {
                    out.append(folded)
                    starts[n] = i
                    ends[n] = i + width
                    n++
                }
                i += width
            }
            return ScanText(text, out.toString(), starts.copyOf(n), ends.copyOf(n))
        }

        private const val DROP = '\u0000'

        /** One code point to one char, or [DROP]. */
        private fun fold(cp: Int): Char {
            val type = Character.getType(cp)
            return when {
                // Any script's decimal digit: Devanagari, Bengali, Arabic-Indic, mathematical bold...
                type == Character.DECIMAL_DIGIT_NUMBER.toInt() -> ('0' + Character.digit(cp, 10))

                // Zero-width spaces, joiners, direction marks, word joiners, BOM: all category Cf.
                type == Character.FORMAT.toInt() -> DROP

                cp in BLANK_FILLERS -> DROP

                cp < 0x80 -> cp.toChar()

                // Full-width ASCII, used to dodge simple pattern matching.
                cp in 0xFF01..0xFF5E -> (cp - 0xFEE0).toChar()

                Character.isSpaceChar(cp) -> ' '

                cp in DASHES -> '-'

                cp == 0x2024 || cp == 0xFF0E || cp == 0x3002 -> '.'

                cp == 0xFF20 || cp == 0xFE6B -> '@'

                // Combining marks stay: they are part of Indic letters.
                cp > 0xFFFF -> '\uFFFD'

                else -> cp.toChar()
            }
        }

        /** Characters that render as nothing (or a blank) but are not category Cf. */
        private val BLANK_FILLERS = setOf(0x034F, 0x115F, 0x1160, 0x17B4, 0x17B5, 0x180E, 0x3164, 0xFFA0)
        private val DASHES = setOf(0x2010, 0x2011, 0x2012, 0x2013, 0x2014, 0x2015, 0x2212, 0xFE58, 0xFE63)
    }
}
