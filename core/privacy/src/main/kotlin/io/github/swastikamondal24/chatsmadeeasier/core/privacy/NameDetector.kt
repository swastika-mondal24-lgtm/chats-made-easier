package io.github.swastikamondal24.chatsmadeeasier.core.privacy

import io.github.swastikamondal24.chatsmadeeasier.core.privacy.DetectionReason.AMBIGUOUS_NAME
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.DetectionReason.COMMON_WORD_NAME
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.DetectionReason.NICKNAME
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.DetectionReason.PARTICIPANT_FULL_NAME
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.DetectionReason.PARTICIPANT_NAME_PART

/**
 * Finds participants' names and nicknames in message text, in any script.
 *
 * Limits, stated honestly: it only knows names from the participant directory.
 * "Ask Sharma ji" is found only if Sharma is part of a participant's name; "Tell R
 * to call me" and "my professor" are not found. Unknown names need contextual
 * understanding (a future NER detector) and are the main reason masking is
 * pseudonymisation, not anonymisation.
 *
 * Matching rules:
 * - Word boundaries are Unicode-aware: a name may not be glued to other letters,
 *   digits or combining marks on its left.
 * - Names ending in an Indic script may be followed by a grammatical suffix
 *   ("\u09B0\u09BE\u09B9\u09C1\u09B2\u09C7\u09B0", Rahul's), so for them only the stem is required; the stem is masked
 *   and the suffix kept.
 * - A name *part* in a cased script must start with a capital (or follow "@"), so
 *   a participant called Rose does not turn "a rose" into a person.
 */
internal object NameDetector : PiiDetector {
    override val name = "names"
    override val supportedTypes = setOf(PiiType.PERSON)

    override fun detect(input: DetectionInput): List<PiiDetection> {
        val directory = input.participants
        val matcher = directory.matcher ?: return emptyList()
        val text = input.text.folded
        val found = ArrayList<PiiDetection>()
        var from = 0
        while (from < text.length) {
            val m = matcher.find(text, from) ?: break
            val start = m.range.first
            val end = m.range.last + 1
            val variant = directory.variants[Canonicalizer.name(m.value)]
            if (variant != null && accept(text, start, end, variant)) {
                found += detection(variant, start, end)
                from = end
            } else {
                from = start + 1
            }
        }
        return found
    }

    private fun accept(text: String, start: Int, end: Int, v: ParticipantDirectory.NameVariant): Boolean {
        if (start > 0 && isWordChar(text[start - 1])) return false
        if (end < text.length && isWordChar(text[end]) && !isIndic(text[end - 1])) return false
        if (v.kind == ParticipantDirectory.VariantKind.NAME_PART) {
            val first = text[start]
            val cased = first.isUpperCase() || first.isLowerCase()
            val afterAt = start > 0 && text[start - 1] == '@'
            if (cased && !first.isUpperCase() && !afterAt) return false
        }
        return true
    }

    private fun detection(v: ParticipantDirectory.NameVariant, start: Int, end: Int): PiiDetection {
        val ambiguous = v.personKeys.size > 1
        val (confidence, reason) = when {
            ambiguous -> 0.8 to AMBIGUOUS_NAME
            v.kind == ParticipantDirectory.VariantKind.FULL_NAME -> 0.97 to PARTICIPANT_FULL_NAME
            v.kind == ParticipantDirectory.VariantKind.NICKNAME -> 0.95 to NICKNAME
            v.isCommonWord -> 0.6 to COMMON_WORD_NAME
            else -> 0.9 to PARTICIPANT_NAME_PART
        }
        // An ambiguous part gets its own identity, so it never borrows one of the candidates' aliases.
        val key = if (ambiguous) "ambiguous:${v.text}" else v.personKeys.single()
        return PiiDetection(PiiType.PERSON, start, end, confidence, name, reasons = setOf(reason), identityKey = key)
    }

    private fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || Character.getType(c).let {
        it == Character.NON_SPACING_MARK.toInt() || it == Character.COMBINING_SPACING_MARK.toInt()
    }

    // Brahmic scripts used in India: Devanagari to Malayalam, plus Sinhala.
    private fun isIndic(c: Char): Boolean = c.code in 0x0900..0x0DFF
}
