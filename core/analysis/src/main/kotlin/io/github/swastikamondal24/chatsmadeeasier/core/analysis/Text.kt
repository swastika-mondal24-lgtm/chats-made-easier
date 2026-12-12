package io.github.swastikamondal24.chatsmadeeasier.core.analysis

/**
 * Text helpers for statistics. Works on masked text only.
 *
 * Words: lower-cased runs of letters (any script, so Devanagari counts too),
 * with apostrophes kept inside words ("don't"). Emoji: code points in the
 * main emoji blocks, with skin-tone modifiers, variation selectors and joiners
 * dropped, so a family emoji counts as its parts (a known simplification: it
 * still ranks the commonly used emoji correctly).
 */
internal object Text {
    private val TAG = Regex("\\b([A-Z]+)_[1-9][0-9]{0,5}\\b")
    private val WORD = Regex("[\\p{L}][\\p{L}\\p{M}']*")

    /** English and Hinglish filler words that would otherwise top every list. */
    val STOP_WORDS: Set<String> = (
        "a an the and or but if so to of in on at for from by with as is am are was were be been being " +
            "it its this that these those i me my we our you your he him his she her they them their " +
            "what which who whom when where why how all any some no not do does did done have has had " +
            "will would can could should shall may might must just also too very then than there here " +
            "up down out about into over again only own same such both each few more most other " +
            "ok okay oh ya yeah yes hmm haha hahaha lol im its dont cant wont ill ive " +
            "hai hain ho hu hoon tha thi the ka ki ke ko se me mein main mai hum tum aap tu " +
            "kya kyu kyun kaise kab kahan nahi nahin na haan han ha bhi to toh hi ye yeh wo woh " +
            "par pe aur ya ek kar karo karna kuch sab abhi bas acha accha achha theek thik"
        ).split(' ').filter { it.isNotEmpty() }.toSet()

    /** The text with every tag removed; [onTag] receives each tag's category (for counting links). */
    fun withoutTags(text: String, onTag: (String) -> Unit): String {
        if (!text.contains('_')) return text
        return TAG.replace(text) { m ->
            onTag(m.groupValues[1])
            " "
        }
    }

    /** Every tag in the text, as written (for example `PERSON_2`). */
    fun tags(text: String): List<String> =
        if (!text.contains('_')) emptyList() else TAG.findAll(text).map { it.value }.toList()

    fun wordCount(text: String): Int = text.split(' ', '\n', '\t').count { it.isNotBlank() }

    fun words(text: String, onWord: (String) -> Unit) {
        for (m in WORD.findAll(text)) {
            val w = m.value.lowercase().trim('\'')
            if (w.length >= 2 && w !in STOP_WORDS) onWord(w)
        }
    }

    fun emoji(text: String, onEmoji: (String) -> Unit) {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (isEmoji(cp)) onEmoji(String(Character.toChars(cp)))
            i += Character.charCount(cp)
        }
    }

    fun isEmoji(cp: Int): Boolean = when (cp) {
        in 0x1F3FB..0x1F3FF -> false

        // skin tones: part of the previous emoji
        in 0x1F300..0x1FAFF -> true

        // pictographs, emoticons, transport, supplemental
        in 0x2600..0x27BF -> true

        // miscellaneous symbols and dingbats
        in 0x1F1E6..0x1F1FF -> false

        // flag letters: pairs, not counted alone
        else -> false
    }
}
