package io.github.swastikamondal24.chatsmadeeasier.core.ingestion

import java.io.ByteArrayOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.util.zip.ZipException
import java.util.zip.ZipInputStream

/**
 * Reads a WhatsApp "export with media" ZIP in one sequential pass and keeps
 * only the candidate transcripts (`.txt` entries), in memory.
 *
 * Why sequential ZipInputStream and not ZipFile: ZipFile needs a real file
 * path, and a shared document on Android is a stream. Copying it to disk
 * first would put the raw chat on disk (THREAT_MODEL T3). The cost: to move
 * past a media entry, ZipInputStream decompresses it. So:
 * - every decompressed byte, media included, counts toward the limit;
 * - skipped entries are drained here, explicitly, in bounded reads, with
 *   cancellation checked between reads;
 * - on any violation the whole archive is abandoned (the caller closes it).
 *
 * Entry names are untrusted: they are checked (no absolute paths, "..",
 * backslashes, NUL, drive letters, over-long or duplicate names) and never
 * used as file paths or put into reports.
 *
 * Nested archives (a .zip someone shared inside the chat) are never opened:
 * they are drained like any other attachment. A ".txt" whose bytes start
 * like a ZIP or a binary file is not a candidate.
 */
internal class ArchiveReader(private val limits: ImportLimits, private val checkCancelled: () -> Unit) {
    class Candidate(val bytes: ByteArray)

    class Contents(val candidates: List<Candidate>, val entries: Int, val decompressedBytes: Long)

    /** Thrown to stop reading; mapped to an [UnsupportedImport] by the pipeline. */
    class Rejected(val reason: UnsupportedImport) : Exception(null, null, false, false)

    /** Counts compressed bytes read from the source, for the ratio check. */
    private class Counting(input: InputStream) : FilterInputStream(input) {
        var count = 0L

        override fun read(): Int = super.read().also { if (it >= 0) count++ }

        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also {
            if (it >
                0
            ) {
                count += it
            }
        }
    }

    fun read(source: InputStream): Contents {
        val counting = Counting(source)
        val zip = ZipInputStream(counting)
        val names = HashSet<String>()
        val candidates = ArrayList<Candidate>()
        var candidateBytes = 0L
        var decompressed = 0L
        var entries = 0
        val buffer = ByteArray(64 * 1024)
        try {
            while (true) {
                checkCancelled()
                val entry = zip.nextEntry ?: break
                entries++
                if (entries > limits.maxEntries) throw Rejected(UnsupportedImport.ARCHIVE_LIMIT_EXCEEDED)
                val name = entry.name
                checkName(name)
                if (!names.add(name.lowercase())) throw Rejected(UnsupportedImport.SUSPICIOUS_ARCHIVE)
                if (entry.isDirectory) continue

                val isCandidate = name.lowercase().endsWith(".txt")
                val kept = if (isCandidate) ByteArrayOutputStream() else null
                var entryBytes = 0L
                while (true) {
                    val n = zip.read(buffer)
                    if (n < 0) break
                    entryBytes += n
                    decompressed += n
                    if (decompressed >
                        limits.maxDecompressedBytes
                    ) {
                        throw Rejected(UnsupportedImport.ARCHIVE_LIMIT_EXCEEDED)
                    }
                    if (decompressed > limits.ratioCheckAfterBytes &&
                        decompressed > counting.count * limits.maxCompressionRatio
                    ) {
                        throw Rejected(UnsupportedImport.ARCHIVE_LIMIT_EXCEEDED)
                    }
                    if (kept != null) {
                        if (entryBytes > limits.maxTranscriptBytes ||
                            candidateBytes + entryBytes > limits.maxCandidateBytes
                        ) {
                            throw Rejected(UnsupportedImport.TOO_LARGE)
                        }
                        kept.write(buffer, 0, n)
                    }
                    if (entryBytes % (1024 * 1024) < n) checkCancelled()
                }
                if (kept != null) {
                    val bytes = kept.toByteArray()
                    val kind = SourceSniffer.classify(bytes, minOf(bytes.size, SourceSniffer.PROBE_BYTES))
                    if (kind == SourceSniffer.Kind.TEXT && bytes.isNotEmpty()) {
                        candidates += Candidate(bytes)
                        candidateBytes += bytes.size
                    }
                }
            }
        } catch (e: ZipException) {
            // Corrupt, truncated, encrypted, or an unsupported method. The message is dropped.
            throw Rejected(UnsupportedImport.UNREADABLE_ARCHIVE)
        } catch (e: java.io.EOFException) {
            throw Rejected(UnsupportedImport.UNREADABLE_ARCHIVE)
        } catch (e: IllegalArgumentException) {
            // ZipInputStream throws this for entry names that are not valid in its charset.
            throw Rejected(UnsupportedImport.UNREADABLE_ARCHIVE)
        }
        return Contents(candidates, entries, decompressed)
    }

    private fun checkName(name: String) {
        val bad = name.isEmpty() ||
            name.length > limits.maxEntryNameChars ||
            name.startsWith("/") ||
            '\\' in name ||
            Char(0) in name ||
            (name.length >= 2 && name[1] == ':') ||
            name.split('/').any { it == ".." }
        if (bad) throw Rejected(UnsupportedImport.SUSPICIOUS_ARCHIVE)
    }
}
