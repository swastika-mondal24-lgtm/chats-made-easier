package io.github.swastikamondal24.chatsmadeeasier.core.analysis

import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.VerifiedConversation
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import java.time.LocalDateTime

/** One message as analysis sees it: masked text and metadata, never a real name. */
class AnalysisMessage(
    val sequence: Long,
    val dateTime: LocalDateTime,
    val senderAlias: Alias?,
    val kind: MessageKind,
    val maskedText: String
) {
    override fun toString(): String =
        "AnalysisMessage(sequence=$sequence, kind=$kind, text=<${maskedText.length} chars>)"
}

/**
 * Marks the one door for saved chats: their stored masked messages, which were
 * a [VerifiedConversation] when saved (step 8b). Kotlin opt-in, so only code
 * that deliberately writes `@OptIn(VerifiedWhenSaved::class)` (the app's
 * StoreShelf) can use it.
 */
@RequiresOptIn(
    message = "Only for a saved chat's stored messages, which were verified when saved and are not marked Check again.",
    level = RequiresOptIn.Level.ERROR
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION)
annotation class VerifiedWhenSaved

/**
 * What analysis accepts (ADR 0014, ADR 0017). The constructor is private, so
 * the only ways in are:
 * - [of]: a [VerifiedConversation] (every message passed masking and the residual scan);
 * - [ofSaved]: a saved chat's stored messages, refused (null) when the chat
 *   needs re-checking because parser, masking or scanner changed since.
 *
 * A pending review, raw text, originals or names cannot be turned into one.
 * (Like a C++ class whose constructor is private and whose static factories
 * check their arguments.)
 */
class AnalysisInput private constructor(val messages: List<AnalysisMessage>) {
    override fun toString(): String = "AnalysisInput(${messages.size} messages)"

    /** The same checked messages, limited to [period] (counted back from the last message). */
    fun within(period: Period): AnalysisInput {
        val since = period.since(messages.lastOrNull()?.dateTime) ?: return this
        return AnalysisInput(messages.filter { it.dateTime >= since })
    }

    companion object {
        fun of(conversation: VerifiedConversation): AnalysisInput = AnalysisInput(
            conversation.messages.map {
                AnalysisMessage(it.sequence, it.dateTime, it.senderAlias, it.kind, it.maskedText)
            }
        )

        @VerifiedWhenSaved
        fun ofSaved(messages: List<AnalysisMessage>, needsReverification: Boolean): AnalysisInput? =
            if (needsReverification) null else AnalysisInput(messages.sortedBy { it.sequence })

        /** Tests in this module only. */
        internal fun ofSavedForTest(messages: List<AnalysisMessage>): AnalysisInput = AnalysisInput(messages)
    }
}
