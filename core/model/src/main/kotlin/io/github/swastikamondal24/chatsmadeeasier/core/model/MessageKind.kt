package io.github.swastikamondal24.chatsmadeeasier.core.model

/**
 * What a line in the export represents.
 *
 * WhatsApp mixes people's messages with system lines ("Asha joined using this
 * group's invite link"). Treating system lines as messages would distort
 * stats ("who talks most") and sentiment, so every message carries a kind.
 *
 * Each constant answers three questions the rest of the app needs:
 * - [requiresSender]: must a person be attached to it?
 * - [countsAsContribution]: does it count in "messages per person" stats?
 * - [hasAnalysableText]: may its text be read for summaries and sentiment?
 */
enum class MessageKind(val requiresSender: Boolean, val countsAsContribution: Boolean, val hasAnalysableText: Boolean) {
    /** A normal message written by a person. */
    TEXT(requiresSender = true, countsAsContribution = true, hasAnalysableText = true),

    /** "<Media omitted>": a photo, video, sticker etc. exported without media. */
    MEDIA_OMITTED(requiresSender = true, countsAsContribution = true, hasAnalysableText = false),

    /** "This message was deleted": the person sent something, but its content is gone. */
    DELETED(requiresSender = true, countsAsContribution = true, hasAnalysableText = false),

    /** Someone joined or was added. */
    MEMBER_JOINED(requiresSender = false, countsAsContribution = false, hasAnalysableText = false),

    /** Someone left or was removed. */
    MEMBER_LEFT(requiresSender = false, countsAsContribution = false, hasAnalysableText = false),

    /** Group name, icon, description or settings changed. */
    GROUP_UPDATE(requiresSender = false, countsAsContribution = false, hasAnalysableText = false),

    /** "Messages are end-to-end encrypted", security code changes and similar notices. */
    SECURITY_EVENT(requiresSender = false, countsAsContribution = false, hasAnalysableText = false),

    /** Missed or completed voice and video calls. */
    CALL_EVENT(requiresSender = false, countsAsContribution = false, hasAnalysableText = false),

    /**
     * A line the parser could not classify. Kept rather than dropped, so it is
     * counted in the import report, but never treated as a person's message.
     */
    UNKNOWN(requiresSender = false, countsAsContribution = false, hasAnalysableText = false)
}
