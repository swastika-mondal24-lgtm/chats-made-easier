package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias

/**
 * Names in, tags out (before the model); tags in, names out (on screen).
 *
 * The model only ever sees masked text (ADR 0014, ADR 0019). The person types
 * real names ("what did Ravi decide?"), so before a prompt is built every
 * member's name in their words becomes that member's tag (PERSON_2). The
 * model's reply uses tags; the screen and the clipboard put names back.
 * Tags that are not members (PHONE_1, EMAIL_1) stay as tags everywhere: the
 * original values are never available to this module.
 */
object Names {
    private val TAG = Regex("\\b[A-Z]+_[1-9][0-9]{0,5}\\b")

    /**
     * Replaces each member's name in [text] with their tag. Whole words only,
     * ignoring case, longest name first (so "Ravi Kumar" wins over "Ravi").
     * First names alone also match when no two members share one.
     */
    fun toTags(text: String, names: Map<Alias, String>): String {
        if (names.isEmpty() || text.isBlank()) return text
        val forms = LinkedHashMap<String, Alias>()
        val firstNames = HashMap<String, MutableList<Alias>>()
        for ((alias, name) in names) {
            val clean = name.trim()
            if (clean.length < 2) continue
            forms[clean.lowercase()] = alias
            val first = clean.substringBefore(' ').lowercase()
            if (first.length >= 2 && first != clean.lowercase()) firstNames.getOrPut(first) { ArrayList() } += alias
        }
        for ((first, aliases) in firstNames) {
            if (aliases.size == 1 && first !in forms) forms[first] = aliases.single()
        }
        var out = text
        for ((form, alias) in forms.entries.sortedByDescending { it.key.length }) {
            // (?<![\p{L}\p{N}]) is "not preceded by a letter or digit": \b does not work for Devanagari names.
            val pattern =
                Regex("(?<![\\p{L}\\p{N}_])" + Regex.escape(form) + "(?![\\p{L}\\p{N}_])", RegexOption.IGNORE_CASE)
            out = pattern.replace(out, alias.value)
        }
        return out
    }

    /** Puts members' names back in place of their tags. Other tags stay as they are. */
    fun restore(text: String, names: Map<Alias, String>): String {
        if (names.isEmpty()) return text
        val byTag = names.entries.associate { it.key.value to it.value }
        return TAG.replace(text) { m -> byTag[m.value] ?: m.value }
    }

    /** Every tag in [text], for checking that the model did not invent members. */
    fun tags(text: String): Set<String> = TAG.findAll(text).map { it.value }.toSet()
}
