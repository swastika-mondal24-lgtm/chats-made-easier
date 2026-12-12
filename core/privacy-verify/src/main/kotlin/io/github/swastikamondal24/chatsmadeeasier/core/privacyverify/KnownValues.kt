package io.github.swastikamondal24.chatsmadeeasier.core.privacyverify

import java.text.Normalizer

/**
 * Values we already know are private for this chat: participants' names, and
 * the real values behind the aliases the masking engine issued (phones, emails,
 * account numbers). If one of them still appears in masked text, the engine
 * missed an occurrence, for example a lower-case name, a name with stretched
 * letters ("Rahuuul"), or a phone number written with dots.
 *
 * This is a deliberately narrow interface: once built, it exposes no values,
 * only counts and the ability to search a [ScanText]. It is held in memory for
 * one import and never logged (toString is redacted). Built in step 7 from the
 * chat's participant list and tag map; the scanner never sees the tag map itself.
 *
 * Matching (all on normalised forms):
 * - numbers (6+ digits): digits only; found across spaces, dots, hyphens and
 *   brackets; a phone's last 10 digits match with or without +91 / 0.
 * - names: NFKC, lower case, letters only, runs of a repeated letter collapsed
 *   ("Raahul" and "rahul" both become "rahul"). Full name = consecutive tokens.
 *   Parts of 3+ letters match alone; Indic-script parts may carry a short
 *   grammatical suffix (a Bengali name + "-er").
 * - other text (emails, UPI ids, handles; 5+ chars): case-insensitive substring.
 */
class KnownValues private constructor(
    private val numbers: Set<String>,
    private val fullNames: Set<List<String>>,
    private val nameParts: Set<String>,
    private val texts: Set<String>
) {
    val size: Int get() = numbers.size + fullNames.size + texts.size

    /*
     * Numbers and texts indexed by their first few characters (a known number
     * has 6+ digits, a known text 5+ characters). Matching then looks at each
     * position of the message once, instead of searching the message once per
     * known value: with 1,250 phone numbers in a 50,000-message chat, the old
     * loop made 60 million searches and was most of the import time on a phone
     * (S24+ speed test, step 10). Same matches, overlapping ones included.
     */
    private val numbersByPrefix: Map<String, List<String>> = numbers.groupBy { it.take(NUMBER_KEY) }
    private val textsByPrefix: Map<String, List<String>> = texts.groupBy { it.take(TEXT_KEY) }

    /** Multi-token names indexed by their first token, so matching is one map lookup per word. */
    private val namesByFirst: Map<String, List<List<String>>> = fullNames.filter { it.size > 1 }.groupBy { it[0] }

    override fun toString(): String = "KnownValues(<$size values>)"

    /** Collects values. Not thread-safe; build once per import. */
    class Builder {
        private val numbers = LinkedHashSet<String>()
        private val fullNames = LinkedHashSet<List<String>>()
        private val parts = LinkedHashSet<String>()
        private val texts = LinkedHashSet<String>()

        /** A phone, account, card or ID number, in any format. Fewer than 6 digits is ignored. */
        fun addNumber(value: String): Builder = apply {
            val digits = value.filter { it.isDigit() }.map { Character.digit(it, 10) }.joinToString("")
            if (digits.length >=
                6
            ) {
                numbers += if (digits.length in 11..13 && phoneTail(digits)) digits.takeLast(10) else digits
            }
        }

        /** A person's name or nickname. */
        fun addName(value: String): Builder = apply {
            val tokens = nameTokens(value)
            if (tokens.size >= 2) fullNames += tokens
            tokens.filter { it.length >= 3 }.forEach { parts += it }
            if (tokens.size == 1 && tokens[0].length >= 3) fullNames += tokens
        }

        /** An email, UPI id, handle or other textual value. Fewer than 5 characters is ignored. */
        fun addText(value: String): Builder = apply {
            val v = value.trim().lowercase()
            if (v.length >= 5) texts += v
        }

        fun build(): KnownValues = KnownValues(numbers.toSet(), fullNames.toSet(), parts.toSet(), texts.toSet())

        private fun phoneTail(d: String): Boolean = d.takeLast(10)[0] in '6'..'9'
    }

    companion object {
        val EMPTY: KnownValues = Builder().build()

        /** Index key lengths: the shortest number and text that are kept (see the Builder). */
        private const val NUMBER_KEY = 6
        private const val TEXT_KEY = 5

        /** Common words that are also names; a match is LOW, not HIGH. */
        private val COMMON = setOf(
            "sunny", "rose", "joy", "hope", "faith", "grace", "happy", "lucky", "honey", "baby", "dolly", "pinky",
            "bunty", "guddu", "munna", "raja", "rani", "sona", "moni", "babu", "mona", "sweety", "angel", "king",
            "may", "june", "april", "summer", "will", "mark", "bill", "jack", "max", "ray", "sky", "star", "dawn",
            "ruby", "jasmine", "lily", "tara", "asha", "kiran", "deep", "prem", "anand", "shanti", "jai", "ram", "dev"
        ).map { word -> collapse(word) }.toSet()

        /** "sunny" -> "suny": the same letter-run collapsing that names get. */
        private fun collapse(word: String): String = buildString {
            for (c in word) {
                if (isEmpty() ||
                    last() != c
                ) {
                    append(c)
                }
            }
        }

        internal fun nameTokens(value: String): List<String> {
            val n = Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase()
            val tokens = ArrayList<String>()
            val cur = StringBuilder()
            for (c in n) {
                if (Character.isLetter(c) || Character.getType(c) == Character.NON_SPACING_MARK.toInt() ||
                    Character.getType(c) == Character.COMBINING_SPACING_MARK.toInt()
                ) {
                    if (cur.isEmpty() || cur.last() != c) cur.append(c)
                } else if (cur.isNotEmpty()) {
                    tokens += cur.toString()
                    cur.clear()
                }
            }
            if (cur.isNotEmpty()) tokens += cur.toString()
            return tokens
        }
    }

    internal fun detector(): ResidualDetector = object : ResidualDetector {
        override val id = "known-values"

        override fun detect(text: ScanText): List<Hit> {
            if (size == 0 && nameParts.isEmpty()) return emptyList()
            val hits = ArrayList<Hit>()
            findNumbers(text, hits)
            findNames(text, hits)
            findTexts(text, hits)
            return hits
        }
    }

    private fun findNumbers(text: ScanText, hits: MutableList<Hit>) {
        if (numbers.isEmpty()) return
        val f = text.folded
        // Digit projection: digits only, with a map back to folded positions.
        val digits = StringBuilder()
        val pos = ArrayList<Int>()
        var lastDigit = -10
        for (i in f.indices) {
            val c = f[i]
            if (c in '0'..'9') {
                // More than 2 separator characters between digits starts a new group.
                if (lastDigit >= 0 && i - lastDigit > 3) digits.append('|').also { pos += i }
                digits.append(c)
                pos += i
                lastDigit = i
            } else if (c !in " -.()+/") {
                if (lastDigit >= 0) digits.append('|').also { pos += i }
                lastDigit = -10
            }
        }
        val projected = digits.toString()
        for (at in 0..projected.length - NUMBER_KEY) {
            // '|' (a group break) is never in a key, so a match never spans two groups.
            val candidates = numbersByPrefix[projected.substring(at, at + NUMBER_KEY)] ?: continue
            for (value in candidates) {
                if (!projected.startsWith(value, at)) continue
                hits += Hit(
                    if (value.length == 10) FindingCategory.PHONE else FindingCategory.NUMBER,
                    Severity.CRITICAL,
                    pos[at],
                    pos[at + value.length - 1] + 1,
                    0.99,
                    FindingReason.KNOWN_VALUE
                )
            }
        }
    }

    private fun findNames(text: ScanText, hits: MutableList<Hit>) {
        if (nameParts.isEmpty()) return
        // Tokenise the folded text the same way names were, remembering positions.
        class Tok(val value: String, val start: Int, val end: Int)
        val toks = ArrayList<Tok>()
        val f = Normalizer.normalize(text.folded, Normalizer.Form.NFKC).let {
            if (it.length ==
                text.folded.length
            ) {
                it
            } else {
                text.folded
            }
        }
        var i = 0
        while (i < f.length) {
            if (!isNameChar(f[i])) {
                i++
                continue
            }
            val start = i
            val cur = StringBuilder()
            while (i < f.length && isNameChar(f[i])) {
                val c = Character.toLowerCase(f[i])
                if (cur.isEmpty() || cur.last() != c) cur.append(c)
                i++
            }
            toks += Tok(cur.toString(), start, i)
        }
        var k = 0
        while (k < toks.size) {
            // Longest full-name match first.
            val full = namesByFirst[toks[k].value].orEmpty()
                .filter { k + it.size <= toks.size && it.indices.all { j -> toks[k + j].value == it[j] } }
                .maxByOrNull { it.size }
            if (full != null) {
                hits +=
                    Hit(
                        FindingCategory.NAME,
                        Severity.CRITICAL,
                        toks[k].start,
                        toks[k + full.size - 1].end,
                        0.97,
                        FindingReason.KNOWN_NAME_FULL
                    )
                k += full.size
                continue
            }
            val t = toks[k]
            val part = when {
                t.value in nameParts -> t.value

                isIndic(t.value) -> nameParts.firstOrNull { p ->
                    isIndic(p) && t.value.startsWith(p) &&
                        t.value.length - p.length <= 3
                }

                else -> null
            }
            if (part != null) {
                val severity = if (part in COMMON) Severity.LOW else Severity.HIGH
                hits +=
                    Hit(
                        FindingCategory.NAME,
                        severity,
                        t.start,
                        t.end,
                        if (part in
                            COMMON
                        ) {
                            0.4
                        } else {
                            0.85
                        },
                        FindingReason.KNOWN_NAME_PART
                    )
            }
            k++
        }
    }

    private fun findTexts(text: ScanText, hits: MutableList<Hit>) {
        if (texts.isEmpty()) return
        val lower = text.lower
        for (at in 0..lower.length - TEXT_KEY) {
            val candidates = textsByPrefix[lower.substring(at, at + TEXT_KEY)] ?: continue
            for (value in candidates) {
                if (!lower.startsWith(value, at)) continue
                hits +=
                    Hit(
                        FindingCategory.EMAIL.takeIf { '@' in value && '.' in value.substringAfter('@') }
                            ?: FindingCategory.PAYMENT,
                        Severity.CRITICAL,
                        at,
                        at + value.length,
                        0.99,
                        FindingReason.KNOWN_VALUE
                    )
            }
        }
    }

    private fun isNameChar(c: Char): Boolean = Character.isLetter(c) ||
        Character.getType(c) == Character.NON_SPACING_MARK.toInt() ||
        Character.getType(c) == Character.COMBINING_SPACING_MARK.toInt()

    private fun isIndic(s: String): Boolean = s.isNotEmpty() && s[0].code in 0x0900..0x0DFF
}
