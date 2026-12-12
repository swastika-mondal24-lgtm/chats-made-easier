package io.github.swastikamondal24.chatsmadeeasier.core.ingestion

import io.github.swastikamondal24.chatsmadeeasier.core.model.DateOrder
import java.io.InputStream

/**
 * How the app hands a shared file to the import. On Android, step 9 wraps a
 * content URI: `open()` calls `ContentResolver.openInputStream(uri)`.
 *
 * The file's name is deliberately absent: WhatsApp names exports after the
 * chat ("WhatsApp Chat with <name>"), so it is private, and nothing here needs it.
 */
interface ImportSource {
    /**
     * True if [open] can be called again and returns the same bytes, as a
     * normal document URI does. A one-shot stream (a pipe) must say false; the
     * import then buffers the transcript in memory, within [ImportLimits].
     */
    val reopenable: Boolean

    /** Opens the file from the start. The import closes every stream it opens. */
    fun open(): InputStream
}

/**
 * The person's answers to earlier questions. An import holds nothing between
 * questions (no raw text waits in memory while the person decides); the app
 * calls [ImportPipeline.run] again with the answer filled in.
 */
data class ImportOptions(
    /** The answer to [ImportResult.NeedsDateOrder]. */
    val dateOrder: DateOrder? = null,
    /** The answer to [ImportResult.NeedsTranscriptSelection]: a [TranscriptCandidate.id]. */
    val transcriptId: String? = null,
    /**
     * Set when the result will be saved (step 8b): the saved chat's digests and
     * secret (re-import keeps its aliases) or a fresh secret (new saved chat).
     * Null for "Analyse once": no digests are computed.
     */
    val continuation: AliasContinuation? = null,
    /**
     * Step 9: keep each message's original text in memory for the person's own
     * original and compare views (display only, never analysed or saved). Off by
     * default; dropped for chats above [ImportLimits.maxOriginalChars].
     */
    val keepOriginals: Boolean = false
)

/**
 * Resource limits. Defaults are sized for a phone; tests shrink them.
 *
 * Every decompressed byte counts toward [maxDecompressedBytes], including
 * media entries that are read only to be skipped (java.util.zip's
 * ZipInputStream has to decompress an entry to move past it).
 */
data class ImportLimits(
    /** Largest transcript, in bytes, read into memory (ZIP entries, one-shot text). */
    val maxTranscriptBytes: Long = 64L * 1024 * 1024,
    /** All candidate transcripts together, in memory at once. */
    val maxCandidateBytes: Long = 128L * 1024 * 1024,
    /** Every byte decompressed from an archive, media included. */
    val maxDecompressedBytes: Long = 4L * 1024 * 1024 * 1024,
    /** Entries in one archive. */
    val maxEntries: Int = 20_000,
    /** Above this many decompressed bytes, a compression ratio over [maxCompressionRatio] means a ZIP bomb. */
    val ratioCheckAfterBytes: Long = 64L * 1024 * 1024,
    val maxCompressionRatio: Int = 200,
    /** Longest entry name accepted. */
    val maxEntryNameChars: Int = 512,
    /** Largest text file streamed from a reopenable source. */
    val maxTextFileBytes: Long = 256L * 1024 * 1024,
    /**
     * Step 9: most original-text characters kept for display (16 million, about 32 MB of
     * Java strings). Above it the import still works, but the original view is unavailable.
     */
    val maxOriginalChars: Long = 16_000_000
) {
    init {
        require(maxTranscriptBytes in 1..maxCandidateBytes) { "maxTranscriptBytes must be 1..maxCandidateBytes" }
        require(maxEntries > 0 && maxCompressionRatio > 1 && maxEntryNameChars > 0) { "invalid ImportLimits" }
    }
}
