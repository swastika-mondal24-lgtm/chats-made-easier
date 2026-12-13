package io.github.swastikamondal24.chatsmadeeasier.core.assist

import kotlin.math.abs

/**
 * One word prepared for matching. [plain]: lower case. [stem]: English
 * ending removed (meeting -> meet). [skeleton]: see [Words.skeleton].
 */
internal class WordKey(val raw: String, val plain: String, val stem: String, val skeleton: String)

/**
 * Word matching that survives how Indian group chats are written:
 * - Hinglish spellings vary: "accha", "acha", "achha"; "theek", "thik".
 * - The question may be in Devanagari and the chat in English letters (kal written in Hindi script and "kal").
 * - English endings vary: "meet", "meeting", "meetings".
 *
 * The trick is a "skeleton": the first letter plus the consonants, with
 * Devanagari written in English letters, the h of kh/th/chh dropped and doubled
 * letters merged. "accha", "acha", "achha" and accha in Hindi script all become "ac".
 * (Python analogy: like Soundex or jellyfish.metaphone, tuned for Hinglish.)
 *
 * Plain Kotlin, no dictionary download, microseconds per word.
 */
internal object Words {
    private val WORD = Regex("[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N}_']*")
    private val TAG = Regex("^[A-Z]+_[1-9][0-9]{0,5}$")
    private val DEVANAGARI = '\u0900'..'\u097F'
    private const val VOWELS = "aeiou"
    private val SUFFIXES = listOf("ing", "ed", "es", "ly", "s")

    fun of(text: String): List<String> = WORD.findAll(text).map { it.value }.toList()

    fun isTag(word: String): Boolean = TAG.matches(word)

    fun key(word: String): WordKey {
        val plain = word.lowercase().replace("'", "")
        return WordKey(word, plain, stem(plain), skeleton(plain))
    }

    /** meeting -> meet, plans -> plan, decided -> decid. Only English letters, only words of 5 or more. */
    fun stem(plain: String): String {
        if (plain.length < 5 || plain.any { it !in 'a'..'z' }) return plain
        for (suffix in SUFFIXES) {
            if (plain.endsWith(suffix) && plain.length - suffix.length >= 3) return plain.dropLast(suffix.length)
        }
        return plain
    }

    /** First letter plus consonants, script and spelling variants folded together. */
    fun skeleton(plain: String): String {
        val latin = (if (plain.any { it in DEVANAGARI }) transliterate(plain) else plain)
            .replace("ph", "f")
            .map {
                when (it) {
                    'w' -> 'v'
                    'z' -> 'j'
                    'q' -> 'k'
                    else -> it
                }
            }.joinToString("")
        if (latin.isEmpty()) return ""
        val out = StringBuilder().append(latin[0])
        for (i in 1 until latin.length) {
            val c = latin[i]
            if (c in VOWELS || !c.isLetterOrDigit()) continue
            // The h of an aspirate (kh, th, chh, bh) is often left out in Hinglish.
            if (c == 'h' && latin[i - 1] !in VOWELS) continue
            if (out.last() != c) out.append(c)
        }
        return out.toString()
    }

    /**
     * True when [q] (from the question) and [w] (from the chat) are the same
     * word, allowing spelling, ending and script differences. Short skeletons
     * must match exactly, so "kal" does not match every word starting with k-l.
     */
    fun same(q: WordKey, w: WordKey): Boolean {
        if (q.plain == w.plain) return true
        if (q.stem.length >= 4 && q.stem == w.stem) return true
        val a = q.skeleton
        val b = w.skeleton
        val short = minOf(a.length, b.length)
        return when {
            short >= 4 -> a.startsWith(b) || b.startsWith(a)
            short == 3 -> a == b || (abs(a.length - b.length) <= 1 && (a.startsWith(b) || b.startsWith(a)))
            short == 2 -> a == b && abs(q.plain.length - w.plain.length) <= 1
            else -> false
        }
    }

    /**
     * Devanagari to English letters, enough for skeletons: consonants keep
     * their inherent "a" unless a vowel sign or virama follows, so bahut in Hindi script gives
     * "bahuta" (skeleton "bht", the same as "bahut").
     */
    fun transliterate(text: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < text.length) {
            val c = text[i]
            val consonant = CONSONANTS[c]
            if (consonant != null) {
                var latin = consonant
                var next = i + 1
                if (next < text.length && text[next] == NUKTA) {
                    latin = NUKTA_FORMS[latin] ?: latin
                    next++
                }
                out.append(latin)
                val after = text.getOrNull(next)
                if (after == null || (after !in SIGNS && after != VIRAMA)) out.append('a')
                i = next
                continue
            }
            when {
                c in VOWEL_LETTERS -> out.append(VOWEL_LETTERS.getValue(c))

                c in SIGNS -> out.append(SIGNS.getValue(c))

                c == '\u0902' || c == '\u0901' -> out.append('n')

                // anusvara, chandrabindu

                c == '\u0903' -> out.append('h')

                // visarga

                c in '\u0966'..'\u096F' -> out.append('0' + (c - '\u0966'))

                // Devanagari digits

                c == VIRAMA -> Unit

                c !in DEVANAGARI -> out.append(c.lowercaseChar())
            }
            i++
        }
        return out.toString()
    }

    private const val NUKTA = '\u093C'
    private const val VIRAMA = '\u094D'

    private val CONSONANTS: Map<Char, String> = mapOf(
        '\u0915' to "k", '\u0916' to "kh", '\u0917' to "g", '\u0918' to "gh", '\u0919' to "n",
        '\u091A' to "ch", '\u091B' to "chh", '\u091C' to "j", '\u091D' to "jh", '\u091E' to "n",
        '\u091F' to "t", '\u0920' to "th", '\u0921' to "d", '\u0922' to "dh", '\u0923' to "n",
        '\u0924' to "t", '\u0925' to "th", '\u0926' to "d", '\u0927' to "dh", '\u0928' to "n",
        '\u0929' to "n", '\u092A' to "p", '\u092B' to "ph", '\u092C' to "b", '\u092D' to "bh",
        '\u092E' to "m", '\u092F' to "y", '\u0930' to "r", '\u0931' to "r", '\u0932' to "l",
        '\u0933' to "l", '\u0934' to "l", '\u0935' to "v", '\u0936' to "sh", '\u0937' to "sh",
        '\u0938' to "s", '\u0939' to "h",
        // Precomposed nukta letters: q, kh, g, z, r, rh, f, y.
        '\u0958' to "q", '\u0959' to "kh", '\u095A' to "g", '\u095B' to "z",
        '\u095C' to "r", '\u095D' to "rh", '\u095E' to "f", '\u095F' to "y"
    )

    private val NUKTA_FORMS = mapOf("k" to "q", "j" to "z", "ph" to "f", "d" to "r", "dh" to "rh")

    private val VOWEL_LETTERS: Map<Char, String> = mapOf(
        '\u0905' to "a", '\u0906' to "aa", '\u0907' to "i", '\u0908' to "ii", '\u0909' to "u",
        '\u090A' to "uu", '\u090B' to "ri", '\u090F' to "e", '\u0910' to "ai", '\u0913' to "o",
        '\u0914' to "au"
    )

    /** Vowel signs (matras) written after a consonant. */
    private val SIGNS: Map<Char, String> = mapOf(
        '\u093E' to "a", '\u093F' to "i", '\u0940' to "i", '\u0941' to "u", '\u0942' to "u",
        '\u0943' to "ri", '\u0947' to "e", '\u0948' to "ai", '\u0949' to "o", '\u094B' to "o",
        '\u094C' to "au"
    )
}
