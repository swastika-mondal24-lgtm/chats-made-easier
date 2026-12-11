package io.github.swastikamondal24.chatsmadeeasier.core.privacyverify

/**
 * Finds digit runs and decides, from their shape and the words around them,
 * how risky they are. Hand-written rather than a regex: a repeated group such
 * as (?:[ -]?[0-9]){9,} recurses once per repetition in Java's engine and can
 * overflow the stack on a long run (we hit exactly that in step 5).
 *
 * A run may contain single separators (space, hyphen, dot, slash, brackets)
 * between digits, and up to two look-alike letters (o/O for 0, l/I for 1)
 * sandwiched between digits, a common way to dodge filters: "98765 4321o".
 *
 * What is deliberately kept visible: amounts (after Rs, the rupee sign,
 * "paid", or followed by "lakh", "/-"...), dates (12-05-2024, 2024-05-12),
 * year ranges (2023-2024) and anything under 4 digits.
 */
internal object NumberRiskDetector : ResidualDetector {
    override val id = "numbers"

    private const val MAX_RUN = 64
    private val SEPARATORS = setOf(' ', '-', '.', '(', ')')
    private val DATE = Regex("^(?:\\d{1,2}[-.]\\d{1,2}[-.]\\d{2,4}|\\d{4}[-.]\\d{1,2}[-.]\\d{1,2})$")
    private val YEAR_RANGE = Regex("^(?:19|20)\\d{2}\\s?-\\s?(?:19|20)?\\d{2}$")

    override fun detect(text: ScanText): List<Hit> {
        if (!text.hasDigit) return emptyList()
        val f = text.folded
        val n = f.length
        val hits = ArrayList<Hit>()
        var i = 0
        while (i < n) {
            if (f[i] !in '0'..'9') {
                i++
                continue
            }
            val digits = StringBuilder()
            var homoglyphs = 0
            var j = i
            var end = i
            while (j < n && digits.length < MAX_RUN) {
                val ch = f[j]
                if (ch in '0'..'9') {
                    digits.append(ch)
                    j++
                    end = j
                } else if (homoglyphs < 2 && homoglyphDigit(ch) != null && sandwiched(f, j)) {
                    digits.append(homoglyphDigit(ch))
                    homoglyphs++
                    j++
                    end = j
                } else if (ch in SEPARATORS) {
                    // Up to two different separators may sit between digits: "(987) 654", "98765 - 43210" is not.
                    var k = j
                    while (k < n && k - j < 2 && f[k] in SEPARATORS) k++
                    val gap = f.substring(j, k)
                    if (k >= n || f[k] !in '0'..'9' || (gap.length == 2 && gap[0] == gap[1])) break
                    // A dot joins only groups of 3+ digits: "12.50" is a decimal, "98765.43210" is not.
                    if ('.' in gap && digitsAhead(f, k) < 3) break
                    j = k
                } else {
                    break
                }
            }
            // Let a run that hit MAX_RUN finish without starting a new hit mid-run.
            while (end < n && f[end] in '0'..'9') end++
            classify(text, i, end, digits.toString(), homoglyphs)?.let { hits += it }
            i = maxOf(end, i + 1)
        }
        return hits
    }

    private fun homoglyphDigit(c: Char): Char? = when (c) {
        'o', 'O' -> '0'
        'l', 'I' -> '1'
        else -> null
    }

    /** A look-alike counts only between digits (or another look-alike then a digit). */
    private fun sandwiched(f: String, j: Int): Boolean {
        if (j == 0 || (homoglyphDigit(f[j - 1]) == null && f[j - 1] !in '0'..'9')) return false
        val next = f.getOrNull(j + 1) ?: return false
        if (next in '0'..'9') return true
        return homoglyphDigit(next) != null && f.getOrNull(j + 2)?.let { it in '0'..'9' } == true
    }

    private fun digitsAhead(f: String, from: Int): Int {
        var k = from
        while (k < f.length && f[k] in '0'..'9') k++
        return k - from
    }

    private fun phoneShape(d: String): Boolean = when (d.length) {
        10 -> d[0] in '6'..'9'
        11 -> d[0] == '0' && d[1] in '6'..'9'
        12 -> d.startsWith("91") && d[2] in '6'..'9'
        13 -> d.startsWith("091") && d[3] in '6'..'9'
        else -> false
    }

    private fun classify(text: ScanText, s: Int, e: Int, d: String, homoglyphs: Int): Hit? {
        val len = d.length
        if (len < 4) return null
        val f = text.folded
        val runText = f.substring(s, e)
        if (DATE.matches(runText) || YEAR_RANGE.matches(runText)) return null
        // Glued to letters ("ref98765", "abc1234"): only long runs matter; the shape detector handles IDs.
        val glued = (s > 0 && (f[s - 1].isLetter() || f[s - 1] == '_')) || (e < f.length && f[e].isLetter())
        if (glued && len < 10) return null
        val before = Context.before(text, s)
        val near = Context.before(text, s, 14)
        val amount =
            Context.AMOUNT_BEFORE.containsMatchIn(near) || Context.AMOUNT_AFTER.containsMatchIn(Context.after(text, e))
        val reason = if (homoglyphs > 0) FindingReason.HOMOGLYPH_DIGITS else null
        fun hit(category: FindingCategory, severity: Severity, confidence: Double, why: FindingReason) =
            Hit(category, severity, s, e, confidence, reason ?: why)
        return when {
            len in 13..19 && !amount ->
                hit(FindingCategory.CARD, Severity.CRITICAL, if (luhnValid(d)) 0.97 else 0.8, FindingReason.CARD_SHAPE)

            phoneShape(d) -> hit(FindingCategory.PHONE, Severity.CRITICAL, 0.95, FindingReason.PHONE_SHAPE)

            len == 12 && d[0] in '2'..'9' && !amount ->
                hit(FindingCategory.GOVERNMENT_ID, Severity.CRITICAL, 0.85, FindingReason.AADHAAR_SHAPE)

            len >= 9 && !amount -> hit(FindingCategory.NUMBER, Severity.HIGH, 0.75, FindingReason.LONG_DIGIT_RUN)

            amount -> null

            Context.CREDENTIAL.containsMatchIn(before) && len <= 8 ->
                hit(FindingCategory.CREDENTIAL, Severity.CRITICAL, 0.9, FindingReason.DIGITS_IN_CONTEXT)

            len >= 6 && Context.ACCOUNT.containsMatchIn(before) ->
                hit(FindingCategory.BANK, Severity.HIGH, 0.8, FindingReason.DIGITS_IN_CONTEXT)

            len == 6 && Context.ADDRESS.containsMatchIn(before) ->
                hit(FindingCategory.ADDRESS, Severity.MEDIUM, 0.7, FindingReason.DIGITS_IN_CONTEXT)

            len >= 8 && Context.PHONE_WORDS.containsMatchIn(before) ->
                hit(FindingCategory.PHONE, Severity.HIGH, 0.75, FindingReason.DIGITS_IN_CONTEXT)

            len in 4..8 && Context.WEAK_CREDENTIAL.containsMatchIn(Context.before(text, s, 20)) ->
                hit(FindingCategory.CREDENTIAL, Severity.HIGH, 0.7, FindingReason.DIGITS_IN_CONTEXT)

            homoglyphs > 0 && len >= 6 -> hit(
                FindingCategory.NUMBER,
                Severity.HIGH,
                0.7,
                FindingReason.HOMOGLYPH_DIGITS
            )

            len >= 6 -> hit(FindingCategory.NUMBER, Severity.LOW, 0.4, FindingReason.LONG_DIGIT_RUN)

            else -> null
        }
    }
}

/**
 * Finds numbers spelt out in words, which no digit pattern can see:
 * "nine eight seven six five four three two one zero", "double seven",
 * Hinglish "nau aath saat", Bengali "noy aat saat", or mixed "98 seven 6".
 *
 * Words such as "do" (Hindi two, English verb), "no", "oh" and "tin" are
 * ambiguous: they count only inside a sequence that already has at least two
 * unambiguous number words, and never at either end of it.
 */
internal object NumberWordDetector : ResidualDetector {
    override val id = "number-words"

    private val TOKEN = Regex("(?<![a-z])[a-z]{1,24}|(?<![0-9])[0-9]{1,64}")
    private val GAP = Regex("^[ ,.\\-]{0,3}$")

    private val WORDS: Map<String, Boolean> = buildMap {
        // value: true if the word is ambiguous on its own.
        listOf(
            "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
            "shunya", "ek", "teen", "char", "chaar", "paanch", "panch", "chhe", "chhah", "chheh", "saat", "aath",
            "nau", "shunno", "dui", "chhoy", "choy", "aat"
        ).forEach { put(it, false) }
        listOf("oh", "o", "do", "no", "tin", "noy", "nao", "che").forEach { put(it, true) }
    }
    private val MULTIPLIERS = mapOf("double" to 2, "triple" to 3)

    private class Tok(val start: Int, val end: Int, val digits: Int, val word: Boolean, val ambiguous: Boolean)

    override fun detect(text: ScanText): List<Hit> {
        val lower = text.lower
        val hits = ArrayList<Hit>()
        val run = ArrayList<Tok>()
        var multiplier = 1
        var prevEnd = -1
        for (m in TOKEN.findAll(lower)) {
            val t = m.value
            val contiguous = prevEnd >= 0 && GAP.matches(lower.substring(prevEnd, m.range.first))
            if (!contiguous) {
                flush(text, run, hits)
                multiplier = 1
            }
            prevEnd = m.range.last + 1
            val start = m.range.first
            val tok = when {
                t[0] in '0'..'9' -> Tok(start, prevEnd, t.length, word = false, ambiguous = false)

                t in MULTIPLIERS -> {
                    multiplier = MULTIPLIERS.getValue(t)
                    Tok(start, prevEnd, 0, word = false, ambiguous = true)
                }

                t in WORDS -> Tok(start, prevEnd, multiplier, word = true, ambiguous = WORDS.getValue(t)).also {
                    multiplier = 1
                }

                else -> null
            }
            if (tok == null) {
                flush(text, run, hits)
                multiplier = 1
                prevEnd = m.range.last + 1
            } else {
                run += tok
            }
        }
        flush(text, run, hits)
        return hits
    }

    private fun flush(text: ScanText, run: MutableList<Tok>, hits: MutableList<Hit>) {
        if (run.isEmpty()) return
        // Trim ambiguous words and dangling multipliers from both ends.
        var a = 0
        var b = run.size - 1
        while (a <= b && run[a].ambiguous) a++
        while (b >= a && run[b].ambiguous) b--
        if (a <= b) {
            val slice = run.subList(a, b + 1)
            val strongWords = slice.count { it.word && !it.ambiguous }
            val total = slice.sumOf { it.digits }
            val start = slice.first().start
            val end = slice.last().end
            val hit = when {
                strongWords < 2 -> null

                total >= 10 -> Hit(
                    FindingCategory.PHONE,
                    Severity.CRITICAL,
                    start,
                    end,
                    0.85,
                    FindingReason.NUMBER_WORDS
                )

                total >= 6 -> Hit(FindingCategory.NUMBER, Severity.HIGH, start, end, 0.75, FindingReason.NUMBER_WORDS)

                total >= 4 && Context.CREDENTIAL.containsMatchIn(Context.before(text, start)) ->
                    Hit(FindingCategory.CREDENTIAL, Severity.CRITICAL, start, end, 0.85, FindingReason.NUMBER_WORDS)

                else -> null
            }
            if (hit != null) hits += hit
        }
        run.clear()
    }
}
