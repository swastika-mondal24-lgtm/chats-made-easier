package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import java.util.concurrent.ConcurrentHashMap

/**
 * Names in, tags out (before the model); tags in, names out (on screen).
 *
 * The model only ever sees masked text (ADR 0014, ADR 0019). The person types
 * real names ("what did Ravi decide?"), so before a prompt is built every
 * person's name in their words becomes that person's tag (PERSON_2). The
 * model's reply uses tags; the screen and the clipboard put the values back:
 * names for PERSON tags and, since step 13c, links for URL tags (ADR 0021).
 * Which values exist is the caller's choice; phone numbers, emails and ID
 * numbers are never passed in, so their tags stay tags.
 */
object Names {
    private val TAG = Regex("\\b[A-Z]+_[1-9][0-9]{0,5}\\b")
    private const val PERSON = "PERSON"

    /** Tolerant tag patterns, one per set of tag families (usually just PERSON and URL), built once. */
    private val loose = ConcurrentHashMap<String, Regex>()

    /**
     * Replaces each person's name in [text] with their tag: members and, since
     * step 13c, people only mentioned. Whole words only, ignoring case, longest
     * name first (so "Ravi Kumar" wins over "Ravi"). First names alone also
     * match when no two people share one.
     */
    fun toTags(text: String, names: Map<Alias, String>): String {
        if (names.isEmpty() || text.isBlank()) return text
        val forms = LinkedHashMap<String, Alias>()
        val firstNames = HashMap<String, MutableList<Alias>>()
        for ((alias, name) in names) {
            // Only people: a link the person pastes into a question stays as typed.
            if (alias.category != PERSON) continue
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

    /**
     * Puts values back in place of their tags: names for PERSON tags, links
     * for URL tags, whatever [values] holds. Tags without a value stay.
     *
     * Small models do not always copy a tag exactly. Besides PERSON_2 they
     * write "Person_2", "PERSON 2", "person-2" and "Person2"; all of those are
     * recognised, for the tag families in [values] only. One exception: a
     * lower-case word, a space and a number ("person 2", "url 3") is ordinary
     * language more often than a mangled tag, so it stays as written.
     *
     * One pass over the text (Python: one re.sub with a function), so a
     * restored link that happens to contain something tag-like is never
     * replaced a second time.
     */
    fun restore(text: String, values: Map<Alias, String>): String {
        if (values.isEmpty() || text.isEmpty()) return text
        val byTag = values.entries.associate { it.key.value to it.value }
        return looseTags(values.keys).replace(text) { m -> canonical(m)?.let { byTag[it] } ?: m.value }
    }

    /**
     * The aliases of [values] that [text] mentions, in any form [restore]
     * accepts, first mention first. For example the links an answer gives.
     */
    fun found(text: String, values: Map<Alias, String>): List<Alias> {
        if (values.isEmpty() || text.isEmpty()) return emptyList()
        val byTag = values.keys.associateBy { it.value }
        return looseTags(values.keys).findAll(text).mapNotNull { m -> canonical(m)?.let { byTag[it] } }
            .distinct()
            .toList()
    }

    /** "Person 2" -> "PERSON_2"; null for the lower-case "person 2" that is probably just words. */
    private fun canonical(m: MatchResult): String? {
        val family = m.groupValues[1]
        val separator = m.groupValues[2]
        if (separator == " " && family == family.lowercase()) return null
        return family.uppercase() + "_" + m.groupValues[3]
    }

    private fun looseTags(aliases: Collection<Alias>): Regex {
        // Families are [A-Z]+ (Alias checks that), so they need no escaping.
        val families = aliases.mapTo(sortedSetOf()) { it.category }.joinToString("|")
        return loose.getOrPut(families) {
            Regex("\\b($families)([ _-]?)([1-9][0-9]{0,5})\\b", RegexOption.IGNORE_CASE)
        }
    }

    /** Every tag in [text], for checking that the model did not invent members. */
    fun tags(text: String): Set<String> = TAG.findAll(text).map { it.value }.toSet()
}
