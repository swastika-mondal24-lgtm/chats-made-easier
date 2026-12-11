package io.github.swastikamondal24.chatsmadeeasier.core.parser

import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind

/**
 * Decides what kind of record a line is, from a table of known WhatsApp phrases.
 *
 * The phrases are data, not code, so adding a language means adding rows. Only
 * English is included in parser version 1: we have not been able to check the
 * exact system strings that a Hindi-locale phone writes, and guessing would
 * misclassify real messages. See DEVELOPERS_GUIDE.md section 9.
 */
internal object MessageClassifier {
    private const val LRM = '\u200E'
    private val BIDI = Regex("[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069]")
    private const val APOS = "['\u2019]"

    private class Phrase(pattern: String, val kind: MessageKind) {
        val regex = Regex(pattern)
    }

    /** System notices that WhatsApp writes without a sender (Android) or after an LRM mark (iOS). */
    private val SYSTEM_PHRASES = listOf(
        Phrase("end-to-end encrypted", MessageKind.SECURITY_EVENT),
        Phrase("security code (with .+ )?changed", MessageKind.SECURITY_EVENT),
        Phrase("^Missed (group )?(voice|video) call", MessageKind.CALL_EVENT),
        Phrase(" joined using (this|the) group${APOS}s invite link$", MessageKind.MEMBER_JOINED),
        Phrase("^.+ added .+$", MessageKind.MEMBER_JOINED),
        Phrase("^.+ joined$", MessageKind.MEMBER_JOINED),
        Phrase("^You were added", MessageKind.MEMBER_JOINED),
        Phrase("^.+ left$", MessageKind.MEMBER_LEFT),
        Phrase("^.+ removed .+$", MessageKind.MEMBER_LEFT),
        Phrase("^You were removed", MessageKind.MEMBER_LEFT),
        Phrase("^.+ created (group \".*\"|this group)$", MessageKind.GROUP_UPDATE),
        Phrase("^.+ changed the subject (from \".*\" )?to \".*\"$", MessageKind.GROUP_UPDATE),
        Phrase("^.+ (changed|deleted) this group${APOS}s icon$", MessageKind.GROUP_UPDATE),
        Phrase("^.+ changed the group (description|name)", MessageKind.GROUP_UPDATE),
        Phrase("^.+ changed their phone number", MessageKind.GROUP_UPDATE),
        Phrase("^You${APOS}re now an admin$", MessageKind.GROUP_UPDATE),
        Phrase("^.+ turned (on|off) disappearing messages", MessageKind.GROUP_UPDATE),
        Phrase("^.+ changed this group${APOS}s settings", MessageKind.GROUP_UPDATE)
    )

    /**
     * Subject and description changes quote user text, which may contain ": ".
     * On Android that would look like a sender split, so these phrases are also
     * checked against the whole line before splitting (see [systemKindOfWholeLine]).
     */
    private val QUOTING_PHRASES = listOf(
        Regex("^.+ created group \".*\"$"),
        Regex("^.+ changed the subject (from \".*\" )?to \".*\"$")
    )

    private val MEDIA = Regex(
        "^<Media omitted>$|^(image|video|audio|sticker|GIF|document|Contact card) omitted$|" +
            "^.+\\sdocument omitted$|^<attached: [^>]+>$"
    )
    private val DELETED = Regex("^(This message was deleted|You deleted this message)\\.?$")
    private val CALL_EXACT = Regex("^Missed (group )?(voice|video) call$")
    private val CALL_IOS = Regex("^(Missed )?(group )?(voice|video) call", RegexOption.IGNORE_CASE)
    private val EDITED_MARK = Regex("[ \\u200E]*<This message was edited>$")

    data class Classified(val kind: MessageKind, val keepsSender: Boolean, val text: String)

    /** For a line with no sender: a system kind, or null if no phrase matches. */
    fun systemKind(text: String): MessageKind? {
        val plain = plain(text)
        return SYSTEM_PHRASES.firstOrNull { it.regex.containsMatchIn(plain) }?.kind
    }

    /** True if the whole text after the header is a notice that quotes user text. */
    fun systemKindOfWholeLine(text: String): MessageKind? {
        val plain = plain(text)
        return if (QUOTING_PHRASES.any { it.matches(plain) }) MessageKind.GROUP_UPDATE else null
    }

    /** For a line with a sender. [text] is everything after "Sender: ". */
    fun classifyWithSender(text: String): Classified {
        val plain = plain(text)
        return when {
            MEDIA.matches(plain) -> Classified(MessageKind.MEDIA_OMITTED, keepsSender = true, text = plain)
            DELETED.matches(plain) -> Classified(MessageKind.DELETED, keepsSender = true, text = plain)
            CALL_EXACT.matches(plain) -> Classified(MessageKind.CALL_EVENT, keepsSender = true, text = plain)
            text.firstOrNull() == LRM -> classifyIosNotice(text, plain)
            else -> Classified(MessageKind.TEXT, keepsSender = true, text = text)
        }
    }

    // iOS writes group notices as "[time] Group name: <LRM>Asha added Ravi". The
    // "sender" is then the group's name, so we drop it.
    private fun classifyIosNotice(text: String, plain: String): Classified {
        if (CALL_IOS.containsMatchIn(plain)) return Classified(MessageKind.CALL_EVENT, keepsSender = true, text = plain)
        val kind = systemKind(plain)
        return if (kind != null) {
            Classified(kind, keepsSender = kind == MessageKind.CALL_EVENT, text = plain)
        } else {
            Classified(MessageKind.TEXT, keepsSender = true, text = text)
        }
    }

    /**
     * Removes WhatsApp's "<This message was edited>" marker from the end of a text
     * message. Applied once the whole message (all its lines) has been read.
     */
    fun stripEditedMark(text: String): String {
        val stripped = EDITED_MARK.replace(text, "")
        return stripped.ifBlank { text }
    }

    /** A sender name without invisible direction marks or surrounding spaces. */
    fun cleanName(name: String): String = plain(name)

    private fun plain(text: String): String = BIDI.replace(text, "").trim()
}
