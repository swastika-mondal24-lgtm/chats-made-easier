package io.github.swastikamondal24.chatsmadeeasier.core.privacy

/**
 * Two views of one message: the [original], which is what gets masked and kept,
 * and a [folded] copy that the detectors search.
 *
 * Folding makes disguised identifiers look ordinary:
 * - any Unicode decimal digit (Devanagari, Bengali, full-width, ...) becomes 0-9;
 * - full-width Latin letters become ASCII;
 * - no-break and thin spaces become a plain space; Unicode dashes become "-";
 * - invisible characters (zero-width space and joiners, direction marks, soft
 *   hyphen, BOM) are dropped, so "98\u200B765..." is still a phone number.
 *
 * The original is never changed by folding. [originalStart] and [originalEnd]
 * map a folded position back to the original ("offset mapping"), so a match
 * replaces exactly the right characters, including any invisible ones inside it,
 * and leaves Bengali conjuncts, emoji sequences and formatting elsewhere intact.
 *
 * C++ analogy: `starts[i]` and `ends[i]` are like an index table from a
 * normalised buffer back into the source buffer.
 */
class DetectionText private constructor(
    val original: String,
    val folded: String,
    private val starts: IntArray,
    private val ends: IntArray
) {
    /** Original index where the folded character at [foldedIndex] came from. */
    fun originalStart(foldedIndex: Int): Int = starts[foldedIndex]

    /** Original index just after the folded range ending (exclusively) at [foldedEnd]. */
    fun originalEnd(foldedEnd: Int): Int = ends[foldedEnd - 1]

    companion object {
        fun of(text: String): DetectionText {
            val out = StringBuilder(text.length)
            val starts = IntArray(text.length)
            val ends = IntArray(text.length)
            var i = 0
            while (i < text.length) {
                val cp = text.codePointAt(i)
                val width = Character.charCount(cp)
                val folded = fold(cp)
                if (folded != null) {
                    for (ch in folded) {
                        starts[out.length] = i
                        ends[out.length] = i + width
                        out.append(ch)
                    }
                }
                i += width
            }
            val n = out.length
            return DetectionText(text, out.toString(), starts.copyOf(n), ends.copyOf(n))
        }

        /** Folds one code point; null means "drop it". */
        internal fun fold(cp: Int): String? = when {
            isIgnorable(cp) -> null

            Character.getType(cp) == Character.DECIMAL_DIGIT_NUMBER.toInt() ->
                ('0' + Character.digit(cp, 10)).toString()

            cp in 0xFF01..0xFF5E -> (cp - 0xFEE0).toChar().toString()

            cp == 0x00A0 || cp == 0x202F || cp == 0x2007 || cp == 0x2009 || cp == 0x3000 -> " "

            cp in 0x2010..0x2015 || cp == 0x2212 -> "-"

            else -> String(Character.toChars(cp))
        }

        private fun isIgnorable(cp: Int): Boolean = cp == 0x00AD || cp == 0x180E || cp == 0xFEFF ||
            cp in 0x200B..0x200F || cp in 0x202A..0x202E || cp in 0x2060..0x2064 || cp in 0x2066..0x2069
    }
}
