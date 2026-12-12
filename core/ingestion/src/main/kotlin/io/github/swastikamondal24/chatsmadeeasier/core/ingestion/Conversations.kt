package io.github.swastikamondal24.chatsmadeeasier.core.ingestion

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.ChatId
import io.github.swastikamondal24.chatsmadeeasier.core.model.MaskedMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.PrivacyStatus
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.PrivacySession
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.ReviewReason
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.AliasSpan
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.PrivacyFinding
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.ScanLimits
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.ScanResult

/**
 * A conversation in which every message passed masking and the residual scan.
 * The constructor is `internal`: only this module can build one, and only
 * after verification. Analysis code (step 10) will accept nothing else, so a
 * future feature cannot forget to filter flagged messages.
 *
 * @property excludedMessages messages left out because the person chose to
 *   exclude flagged ones; they stay in [PendingReview] for reading on screen.
 */
class VerifiedConversation internal constructor(
    val chatId: ChatId,
    messages: List<MaskedMessage>,
    val excludedMessages: Int,
    transcriptSha256: ByteArray,
    /** Tool versions this conversation was verified with. */
    val versions: ToolVersions,
    /** Residual findings by category and severity (counts only). */
    val findingCounts: List<FindingCount>,
    /** Keyed digests of every identity, present only when the import had an [AliasContinuation]. */
    val aliasDigests: List<AliasDigest>,
    /** The continuation the import ran with (null for "Analyse once"). Compared by identity, never exposed. */
    private val continuation: AliasContinuation? = null,
    /** Findings the person marked "not sensitive" plus engine flags they confirmed (step 9). Counts only. */
    val personApproved: Int = 0
) {
    /**
     * True if this conversation was imported with exactly [candidate] (the
     * same object). The store uses it to refuse a conversation imported for
     * a different chat, whose aliases would not line up.
     */
    fun wasImportedWith(candidate: AliasContinuation): Boolean = continuation === candidate

    /** A copy taken at construction: the caller cannot add an unverified message later. */
    val messages: List<MaskedMessage> = java.util.Collections.unmodifiableList(ArrayList(messages))
    private val sha = transcriptSha256.copyOf()

    /** SHA-256 of the transcript bytes, so the store can recognise the exact same file imported twice. */
    val transcriptSha256: ByteArray get() = sha.copyOf()

    init {
        // A belt-and-braces check: a bug elsewhere in this module must not create an unsafe one.
        check(
            this.messages.all {
                it.privacyStatus == PrivacyStatus.MASKED
            }
        ) { "unverified message in VerifiedConversation" }
        require(sha.size == 32) { "transcriptSha256 must be 32 bytes" }
    }

    override fun toString(): String =
        "VerifiedConversation(chatId=$chatId, messages=${messages.size}, excluded=$excludedMessages)"
}

/**
 * An imported conversation with messages that need review. Holds every
 * masked message (so the person can read the chat) and, per flagged message,
 * the residual findings. Findings hold positions only; the text they point at
 * is in the message.
 */
class PendingReview internal constructor(
    val chatId: ChatId,
    val messages: List<MaskedMessage>,
    /** Residual findings by message sequence. A flagged message may have none if only the engine flagged it. */
    val findings: Map<Long, List<PrivacyFinding>>,
    private val transcriptSha256: ByteArray,
    private val versions: ToolVersions,
    private val findingCounts: List<FindingCount>,
    private val aliasDigests: List<AliasDigest>,
    private val continuation: AliasContinuation? = null,
    /** What the review session needs; built by the import. Null only in tests of the simple path. */
    private val context: ReviewContext? = null
) {
    val flaggedMessages: Int get() = messages.count { it.privacyStatus != PrivacyStatus.MASKED }

    private var review: ReviewSession? = null

    /**
     * The simplest way out: keep only the messages that passed. The review
     * screen ([startReview]) lets the person mask, correct or leave out each one.
     */
    fun excludeFlagged(): VerifiedConversation {
        val kept = messages.filter { it.privacyStatus == PrivacyStatus.MASKED }
        return VerifiedConversation(
            chatId,
            kept,
            messages.size - kept.size,
            transcriptSha256,
            versions,
            findingCounts,
            aliasDigests,
            continuation
        )
    }

    /** The review session for this import (one per import; later calls return the same session). */
    @Synchronized
    fun startReview(): ReviewSession {
        review?.let { return it }
        val c = checkNotNull(context) { "this PendingReview was not built by an import" }
        return ReviewSession(
            chatId, messages, c.spans, c.results, c.engineReasons, c.session, c.senders, c.scanLimits,
            transcriptSha256, versions, continuation, c.display
        ).also { review = it }
    }

    override fun toString(): String =
        "PendingReview(chatId=$chatId, messages=${messages.size}, flagged=$flaggedMessages)"
}

/** Everything a [ReviewSession] needs from the import, kept inside this module. */
internal class ReviewContext(
    val session: PrivacySession,
    val senders: Set<String>,
    val scanLimits: ScanLimits,
    val spans: Map<Long, List<AliasSpan>>,
    val results: Map<Long, ScanResult>,
    val engineReasons: Map<Long, Set<ReviewReason>>,
    val display: LocalDisplay
)

/**
 * Marks APIs that return real names and values behind aliases. Calling one
 * needs `@OptIn(RawIdentityAccess::class)`, which makes every such use
 * visible in code review. Only storage (step 8, encrypted) should opt in.
 */
@RequiresOptIn(
    message = "Returns real identities. Only encrypted storage may use this.",
    level = RequiresOptIn.Level.ERROR
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION)
annotation class RawIdentityAccess

/** One alias and what it stands for. */
class IdentityEntry(val alias: Alias, val category: String, val value: String) {
    override fun toString(): String = "IdentityEntry($alias, $category, <redacted>)"
}

/**
 * The reversible part of masking, kept behind a narrow interface instead of
 * handing out the engine's tag map:
 * - [displayName] restores a person's alias for the screen (the person is
 *   reading their own chat). Only PERSON aliases; phones, emails and other
 *   values cannot be restored through it.
 * - [entries] returns everything, for encrypted storage only, behind
 *   [RawIdentityAccess].
 *
 * Never put this, or anything from it, into a prompt, a log or an export.
 */
class IdentityVault internal constructor(private val byAlias: Map<Alias, IdentityEntry>) {
    val size: Int get() = byAlias.size

    fun displayName(alias: Alias): String? = byAlias[alias]?.takeIf { it.category == "PERSON" }?.value

    @RawIdentityAccess
    fun entries(): List<IdentityEntry> = byAlias.values.toList()

    override fun toString(): String = "IdentityVault(<$size entries>)"
}
