package io.github.swastikamondal24.chatsmadeeasier.core.ingestion

import io.github.swastikamondal24.chatsmadeeasier.core.model.ImportReport
import io.github.swastikamondal24.chatsmadeeasier.core.parser.DateOrderPreview
import java.time.LocalDateTime

/**
 * The outcome of one import. Only [Ready] carries a [VerifiedConversation],
 * the one type analysis code will accept (step 10), so "the import worked"
 * and "every message is safe for a model" cannot be confused.
 */
sealed interface ImportResult {
    /** Every message passed masking and the residual scan. */
    class Ready(
        val conversation: VerifiedConversation,
        val summary: ImportSummary,
        val identities: IdentityVault,
        /** Display-only: originals and alias values for the screen (step 9). Never input to analysis. */
        val display: LocalDisplay = LocalDisplay.EMPTY
    ) : ImportResult {
        override fun toString(): String = "Ready($summary)"
    }

    /**
     * Imported and masked, but some messages need the person's review. Nothing
     * here may reach a model until [PendingReview.excludeFlagged] (or, in step
     * 9, fixing each finding) produces a [VerifiedConversation].
     */
    class ReviewRequired(
        val pending: PendingReview,
        val summary: ImportSummary,
        val identities: IdentityVault,
        /** Display-only, shared with [PendingReview.startReview]'s session. */
        val display: LocalDisplay = LocalDisplay.EMPTY
    ) : ImportResult {
        override fun toString(): String = "ReviewRequired($summary)"
    }

    /** Every date reads both ways. Ask, then run again with [ImportOptions.dateOrder]. */
    class NeedsDateOrder(val preview: DateOrderPreview) : ImportResult {
        override fun toString(): String = "NeedsDateOrder"
    }

    /** The archive holds more than one valid chat. Ask, then run again with [ImportOptions.transcriptId]. */
    class NeedsTranscriptSelection(val candidates: List<TranscriptCandidate>) : ImportResult {
        override fun toString(): String = "NeedsTranscriptSelection(${candidates.size} candidates)"
    }

    /** The file cannot be imported, for a reason the person can act on. */
    class Unsupported(val reason: UnsupportedImport) : ImportResult {
        override fun toString(): String = "Unsupported($reason)"
    }

    /** Something went wrong. [error] is a code, never a message: exception text can contain chat content. */
    class Failed(val stage: ImportStage, val error: ImportError) : ImportResult {
        override fun toString(): String = "Failed($stage, $error)"
    }

    data object Cancelled : ImportResult
}

/**
 * One possible chat inside an archive. No entry name: archive names are chat
 * titles. [id] is the first 16 hex digits of the transcript's SHA-256, so a
 * selection still means the same transcript if the archive is listed in a
 * different order next time.
 */
data class TranscriptCandidate(
    val id: String,
    val recognisedMessages: Int,
    val firstMessageAt: LocalDateTime?,
    val lastMessageAt: LocalDateTime?
)

/** Why a file cannot be imported. Each maps to one explanation in the UI (step 9). */
enum class UnsupportedImport {
    EMPTY_FILE,
    NOT_A_WHATSAPP_EXPORT,

    /** Some headers parse, but too few lines look like a chat (a random text file with one date in it). */
    INSUFFICIENT_STRUCTURE,
    YEAR_FIRST_DATES,
    CONFLICTING_DATE_ORDER,

    /** A PDF, image, audio or other binary file. */
    NOT_TEXT,
    UNSUPPORTED_ENCODING,

    /** Bytes that are not valid in the file's encoding. Rejected: a bad byte inside a number could hide it from masking. */
    MALFORMED_TEXT,

    /** A one-shot source, or an archive transcript, larger than the memory limit. */
    TOO_LARGE,
    ARCHIVE_LIMIT_EXCEEDED,

    /** Absolute paths, "..", backslashes, very long or duplicate names. */
    SUSPICIOUS_ARCHIVE,

    /** Corrupt, truncated, password-protected, or a compression method the JDK cannot read. */
    UNREADABLE_ARCHIVE,
    NO_TRANSCRIPT_IN_ARCHIVE,

    /** [ImportOptions.transcriptId] does not match any transcript in this archive. */
    TRANSCRIPT_NOT_FOUND
}

enum class ImportStage { OPENING, ARCHIVE, DECODING, PARSING, MASKING, VERIFYING }

enum class ImportError {
    /** Reading the source failed (permission expired, provider error). Ask the person to share the file again. */
    IO_ERROR,

    /** The source returned different bytes on different passes. Nothing was kept; try again. */
    SOURCE_CHANGED,

    /** The masking engine could not mask a message. Fail-closed: the whole import stops. */
    MASKING_FAILED,

    /** An unexpected error. */
    INTERNAL
}

enum class SourceKind { TEXT, ZIP }

enum class TextEncoding { UTF_8, UTF_16LE, UTF_16BE }

/** What the import did, without any chat content or names. Safe to show and to log. */
data class ImportSummary(
    val sourceKind: SourceKind,
    val encoding: TextEncoding,
    val parse: ImportReport,
    val messages: Int,
    val passed: Int,
    val reviewRequired: Int,
    val blocked: Int,
    /** Messages the engine itself flagged (ambiguous name, alias collision, new sender). */
    val engineFlagged: Int,
    val archiveEntries: Int,
    val decompressedBytes: Long
)
