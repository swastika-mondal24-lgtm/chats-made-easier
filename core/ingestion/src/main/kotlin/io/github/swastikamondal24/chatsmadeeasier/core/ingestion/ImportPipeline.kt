package io.github.swastikamondal24.chatsmadeeasier.core.ingestion

import io.github.swastikamondal24.chatsmadeeasier.core.model.ChatId
import io.github.swastikamondal24.chatsmadeeasier.core.model.DateOrder
import io.github.swastikamondal24.chatsmadeeasier.core.model.ImportReport
import io.github.swastikamondal24.chatsmadeeasier.core.model.MaskedMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.PrivacyStatus
import io.github.swastikamondal24.chatsmadeeasier.core.model.RawMessage
import io.github.swastikamondal24.chatsmadeeasier.core.parser.ParseOutcome
import io.github.swastikamondal24.chatsmadeeasier.core.parser.ProgressListener
import io.github.swastikamondal24.chatsmadeeasier.core.parser.UnsupportedReason
import io.github.swastikamondal24.chatsmadeeasier.core.parser.WhatsAppParser
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.IdentityRegistry
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.MaskOutcome
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.ParticipantDirectory
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.PrivacySession
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.AliasSpan
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.PrivacyFinding
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.ResidualPiiScanner
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.ResidualRiskPolicy
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.ScanLimits
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.ScanMessage
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.ScanResult
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.FilterReader
import java.io.IOException
import java.io.InputStream
import java.io.Reader
import java.io.SequenceInputStream
import java.nio.charset.CharacterCodingException
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/** Progress per stage. [count] is lines read while parsing, messages while verifying. */
fun interface ImportProgress {
    fun onProgress(stage: ImportStage, count: Int)
}

/**
 * Phase 1, step 7: one shared file in, one [ImportResult] out.
 *
 * ```
 * open + container check (ZIP / text / binary)
 *   ZIP:  one pass over the archive, every byte counted, .txt candidates kept in memory,
 *         candidates validated as chats, pick one or ask
 *   text: reopenable source -> stream it on each pass; one-shot -> buffer within limits
 * choose encoding (BOM, else strict UTF-8)
 * parser pass 1: format and date order        -+
 * parser pass 2: exact sender list            -+- each pass hashed (SHA-256);
 *   build ParticipantDirectory + PrivacySession |   all hashes must match
 * parser pass 3: each RawMessage masked at once -+
 * structure check (enough of the file looks like a chat)
 * residual scan of the whole masked conversation (with KnownValues)
 * Ready (all passed) or ReviewRequired
 * ```
 *
 * Nothing is written to disk, and a RawMessage never outlives the sink call
 * that masks it. Cancellation: [run]'s `isCancelled` is checked every 1,000
 * lines and between archive reads; the result is then [ImportResult.Cancelled].
 * A coroutine CancellationException thrown by the caller is rethrown.
 *
 * Stateless: one instance can run imports one after another or in parallel.
 */
class ImportPipeline internal constructor(
    private val limits: ImportLimits,
    private val scanLimits: ScanLimits,
    /** Tests replace this to prove that one failed message stops the whole import. */
    private val mask: (PrivacySession, RawMessage) -> MaskOutcome
) {
    constructor(limits: ImportLimits = ImportLimits(), scanLimits: ScanLimits = ScanLimits()) :
        this(limits, scanLimits, { session, raw -> session.mask(raw, WhatsAppParser.PARSER_VERSION) })

    companion object {
        /** Versions of parser, masking engine and scanner in this build. Stored chats verified with older ones need re-checking. */
        val CURRENT_VERSIONS =
            ToolVersions(
                WhatsAppParser.PARSER_VERSION,
                PrivacySession.ENGINE_VERSION,
                ResidualPiiScanner.SCANNER_VERSION
            )

        private fun sha256(): MessageDigest = MessageDigest.getInstance("SHA-256")

        internal fun idOf(bytes: ByteArray): String =
            sha256().digest(bytes).take(8).joinToString("") { "%02x".format(it) }
    }

    private class Cancelled : Exception(null, null, false, false)
    private class MaskingAborted : Exception(null, null, false, false)
    private class SourceChanged : Exception(null, null, false, false)

    private class Transcript(val bytesOrNull: ByteArray?, val reopen: (() -> InputStream)?) {
        fun open(): InputStream = bytesOrNull?.let { ByteArrayInputStream(it) } ?: reopen!!()
    }

    fun run(
        source: ImportSource,
        options: ImportOptions = ImportOptions(),
        progress: ImportProgress = ImportProgress { _, _ -> },
        isCancelled: () -> Boolean = { false }
    ): ImportResult {
        var stage = ImportStage.OPENING
        val check = { if (isCancelled()) throw Cancelled() }
        return try {
            check()
            val stream = source.open()
            stream.use { input ->
                val head = ByteArray(SourceSniffer.PROBE_BYTES)
                val headLength = readFully(input, head)
                when (SourceSniffer.classify(head, headLength)) {
                    SourceSniffer.Kind.BINARY -> ImportResult.Unsupported(UnsupportedImport.NOT_TEXT)

                    SourceSniffer.Kind.EMPTY_ZIP -> ImportResult.Unsupported(UnsupportedImport.NO_TRANSCRIPT_IN_ARCHIVE)

                    SourceSniffer.Kind.ZIP -> {
                        stage = ImportStage.ARCHIVE
                        val whole = SequenceInputStream(ByteArrayInputStream(head, 0, headLength), input)
                        val contents = ArchiveReader(limits, check).read(whole)
                        val picked = pickTranscript(contents, options, check)
                        if (picked is ImportResult) {
                            picked
                        } else {
                            stage = ImportStage.PARSING
                            importTranscript(
                                Transcript(picked as ByteArray, null),
                                SourceKind.ZIP,
                                contents.entries,
                                contents.decompressedBytes,
                                options,
                                progress,
                                check,
                                isCancelled
                            ) { stage = it }
                        }
                    }

                    SourceSniffer.Kind.TEXT -> {
                        val transcript = if (source.reopenable) {
                            Transcript(null) { LimitedInputStream(source.open(), limits.maxTextFileBytes) }
                        } else {
                            // One-shot source: keep the bytes now, while the stream is still open.
                            val buffer = ByteArrayOutputStream()
                            buffer.write(head, 0, headLength)
                            copyLimited(
                                input,
                                buffer,
                                alreadyRead = headLength.toLong(),
                                max = limits.maxTranscriptBytes
                            )
                            Transcript(buffer.toByteArray(), null)
                        }
                        stage = ImportStage.PARSING
                        importTranscript(transcript, SourceKind.TEXT, 0, 0, options, progress, check, isCancelled) {
                            stage =
                                it
                        }
                    }
                }
            }
        } catch (e: Cancelled) {
            ImportResult.Cancelled
        } catch (e: ArchiveReader.Rejected) {
            ImportResult.Unsupported(e.reason)
        } catch (e: CharacterCodingException) {
            ImportResult.Unsupported(UnsupportedImport.MALFORMED_TEXT)
        } catch (e: MaskingAborted) {
            ImportResult.Failed(ImportStage.MASKING, ImportError.MASKING_FAILED)
        } catch (e: SourceChanged) {
            ImportResult.Failed(ImportStage.PARSING, ImportError.SOURCE_CHANGED)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            ImportResult.Failed(stage, ImportError.IO_ERROR)
        } catch (e: Exception) {
            ImportResult.Failed(stage, ImportError.INTERNAL)
        } catch (e: StackOverflowError) {
            ImportResult.Failed(stage, ImportError.INTERNAL)
        }
    }

    /** Returns the chosen transcript's bytes, or an [ImportResult] to hand back (a question or a refusal). */
    private fun pickTranscript(contents: ArchiveReader.Contents, options: ImportOptions, check: () -> Unit): Any {
        val all = contents.candidates.map { it.bytes }
        if (all.isEmpty()) return ImportResult.Unsupported(UnsupportedImport.NO_TRANSCRIPT_IN_ARCHIVE)
        if (options.transcriptId != null) {
            return all.firstOrNull { idOf(it) == options.transcriptId }
                ?: ImportResult.Unsupported(UnsupportedImport.TRANSCRIPT_NOT_FOUND)
        }
        if (all.size == 1) return all[0]
        // Several .txt files: keep the ones that really are chats (a shared notes.txt is not).
        val valid = all.mapNotNull { bytes -> inspect(bytes, options.dateOrder, check)?.let { bytes to it } }
        return when (valid.size) {
            0 -> ImportResult.Unsupported(UnsupportedImport.NO_TRANSCRIPT_IN_ARCHIVE)

            1 -> valid[0].first

            else -> ImportResult.NeedsTranscriptSelection(
                valid.map { (bytes, report) ->
                    TranscriptCandidate(
                        idOf(bytes),
                        report.recognisedRecords,
                        report.firstMessageAt,
                        report.lastMessageAt
                    )
                }
            )
        }
    }

    /** A dry parse of a candidate (nothing kept) to see whether it is a chat and to describe it. */
    private fun inspect(bytes: ByteArray, dateOrder: DateOrder?, check: () -> Unit): ImportReport? {
        val choice = TextDecoding.choose(bytes, minOf(bytes.size, 4)) as? TextDecoding.Choice.Supported ?: return null
        val outcome = try {
            WhatsAppParser.parse(
                openText = { TextDecoding.strictReader(ByteArrayInputStream(bytes), choice, sha256()) },
                sink = { },
                // Only for counting: the real import asks if the order is undecided.
                dateOrderOverride = dateOrder ?: DateOrder.DAY_FIRST,
                checkCancelled = check
            )
        } catch (e: CharacterCodingException) {
            return null
        }
        val report = (outcome as? ParseOutcome.Success)?.report ?: return null
        return report.takeIf { StructureCheck.plausible(it) }
    }

    private fun importTranscript(
        transcript: Transcript,
        kind: SourceKind,
        archiveEntries: Int,
        decompressed: Long,
        options: ImportOptions,
        progress: ImportProgress,
        check: () -> Unit,
        isCancelled: () -> Boolean,
        setStage: (ImportStage) -> Unit
    ): ImportResult {
        val head = ByteArray(4)
        val headLength = transcript.open().use { readFully(it, head) }
        val choice = TextDecoding.choose(head, headLength) as? TextDecoding.Choice.Supported
            ?: return ImportResult.Unsupported(UnsupportedImport.UNSUPPORTED_ENCODING)

        // Every pass's bytes are hashed; if the source changes between passes, nothing is kept.
        val digests = ArrayList<ByteArray>()
        val openText: () -> Reader = {
            val digest = sha256()
            val reader = TextDecoding.strictReader(transcript.open(), choice, digest)
            object : FilterReader(reader) {
                override fun close() {
                    super.close()
                    digests += digest.digest()
                }
            }
        }

        val chatId = ChatId.random()
        var session: PrivacySession? = null
        var senders: Set<String> = emptySet()
        val masked = ArrayList<MaskOutcome.Masked>()
        // Display-only originals (step 9): kept in memory when asked, within a budget.
        var originals: HashMap<Long, String>? = if (options.keepOriginals) HashMap() else null
        var originalChars = 0L
        val secretRanges = HashMap<Long, List<IntRange>>()
        val outcome = WhatsAppParser.parse(
            openText = openText,
            sink = { raw ->
                // The RawMessage itself lives only for this call; only its text may be kept for display.
                when (val o = mask(session!!, raw)) {
                    is MaskOutcome.Masked -> {
                        masked += o
                        originals?.let { kept ->
                            originalChars += raw.text.length
                            if (originalChars > limits.maxOriginalChars) {
                                originals = null
                            } else {
                                kept[raw.sequence] = raw.text
                                val secrets = o.spans.filter { LocalDisplay.riskOf(it.type) == DisplayRisk.SECRET }
                                if (secrets.isNotEmpty()) {
                                    secretRanges[raw.sequence] =
                                        secrets.map { it.start until it.end }
                                }
                            }
                        }
                    }

                    is MaskOutcome.Failed -> throw MaskingAborted()
                }
            },
            dateOrderOverride = options.dateOrder,
            progress = ProgressListener { lines, pass ->
                val s = if (pass >= 3) ImportStage.MASKING else ImportStage.PARSING
                setStage(s)
                progress.onProgress(s, lines)
            },
            checkCancelled = check,
            onSendersKnown = { known ->
                senders = known
                val continuation = options.continuation
                val registry = if (continuation == null) {
                    IdentityRegistry()
                } else {
                    IdentityRegistry({ type, key -> continuation.previousAlias(type.name, key) }, continuation.reserved)
                }
                session = PrivacySession(chatId, ParticipantDirectory.build(known), registry = registry)
            }
        )
        val report = when (outcome) {
            is ParseOutcome.NeedsDateOrder -> return ImportResult.NeedsDateOrder(outcome.preview)
            is ParseOutcome.Unsupported -> return ImportResult.Unsupported(map(outcome.reason))
            is ParseOutcome.Success -> outcome.report
        }
        if (digests.size < 2 || digests.any { !it.contentEquals(digests[0]) }) throw SourceChanged()
        if (!StructureCheck.plausible(report)) return ImportResult.Unsupported(UnsupportedImport.INSUFFICIENT_STRUCTURE)

        setStage(ImportStage.VERIFYING)
        val activeSession = session ?: return ImportResult.Failed(ImportStage.MASKING, ImportError.INTERNAL)
        val tagMap = activeSession.tagMap()
        val scanner =
            ResidualPiiScanner(
                KnownValuesAdapter.build(tagMap, senders),
                ResidualRiskPolicy.IMPORT,
                scanLimits,
                isCancelled
            )
        val scan = scanner.scanConversation(
            masked.map { m ->
                ScanMessage(
                    m.message.sequence,
                    m.message.senderAlias?.value,
                    m.message.maskedText,
                    m.spans.map { AliasSpan(it.alias, it.outputStart, it.outputEnd) }
                )
            }
        )
        if (!scan.completed) return ImportResult.Cancelled
        progress.onProgress(ImportStage.VERIFYING, masked.size)
        val results = scan.results.toMap()

        val messages = ArrayList<MaskedMessage>(masked.size)
        val findings = HashMap<Long, List<PrivacyFinding>>()
        var passed = 0
        var blocked = 0
        var engineFlagged = 0
        for (m in masked) {
            val r = results[m.message.sequence] ?: ScanResult.Failed(m.message.sequence, "Missing")
            val engineFlag = m.message.privacyStatus != PrivacyStatus.MASKED
            if (engineFlag) engineFlagged++
            val ok = r is ScanResult.Passed && !engineFlag
            if (ok) passed++
            if (r is ScanResult.Blocked) blocked++
            if (r.findings.isNotEmpty() && !ok) findings[m.message.sequence] = r.findings
            messages += m.message.copy(privacyStatus = if (ok) PrivacyStatus.MASKED else PrivacyStatus.REVIEW_REQUIRED)
        }
        val summary = ImportSummary(
            sourceKind = kind, encoding = choice.encoding, parse = report, messages = messages.size, passed = passed,
            reviewRequired = messages.size - passed, blocked = blocked, engineFlagged = engineFlagged,
            archiveEntries = archiveEntries, decompressedBytes = decompressed
        )
        val vault =
            IdentityVault(tagMap.entries.mapValues { (alias, e) -> IdentityEntry(alias, e.type.name, e.display) })
        val versions =
            ToolVersions(
                WhatsAppParser.PARSER_VERSION,
                PrivacySession.ENGINE_VERSION,
                ResidualPiiScanner.SCANNER_VERSION
            )
        val counts = results.values.flatMap { it.findings }
            .groupingBy { it.category.name to it.severity.name }
            .eachCount()
            .map { (k, n) -> FindingCount(k.first, k.second, n) }
            .sortedWith(compareBy({ it.category }, { it.severity }))
        val aliasDigests = options.continuation?.let { c ->
            tagMap.entries.map { (alias, e) ->
                AliasDigest(alias, e.type.name, c.digest(e.type.name, e.key), AliasContinuation.CANONICAL_VERSION)
            }
        }.orEmpty()
        val sha = digests[0]
        val display = LocalDisplay(originals, if (originals == null) emptyMap() else secretRanges, tagMap)
        return if (passed == messages.size) {
            ImportResult.Ready(
                VerifiedConversation(chatId, messages, 0, sha, versions, counts, aliasDigests, options.continuation),
                summary,
                vault,
                display
            )
        } else {
            val context = ReviewContext(
                activeSession,
                senders,
                scanLimits,
                masked.associate { m ->
                    m.message.sequence to m.spans.map { AliasSpan(it.alias, it.outputStart, it.outputEnd) }
                },
                results,
                masked.filter { it.reviewReasons.isNotEmpty() }.associate { it.message.sequence to it.reviewReasons },
                display
            )
            ImportResult.ReviewRequired(
                PendingReview(
                    chatId, messages, findings, sha, versions, counts, aliasDigests, options.continuation, context
                ),
                summary,
                vault,
                display
            )
        }
    }

    private fun map(reason: UnsupportedReason): UnsupportedImport = when (reason) {
        UnsupportedReason.EMPTY_FILE -> UnsupportedImport.EMPTY_FILE
        UnsupportedReason.NOT_A_WHATSAPP_EXPORT -> UnsupportedImport.NOT_A_WHATSAPP_EXPORT
        UnsupportedReason.YEAR_FIRST_DATES -> UnsupportedImport.YEAR_FIRST_DATES
        UnsupportedReason.CONFLICTING_DATE_ORDER -> UnsupportedImport.CONFLICTING_DATE_ORDER
    }

    private fun readFully(input: InputStream, into: ByteArray): Int {
        var n = 0
        while (n < into.size) {
            val r = input.read(into, n, into.size - n)
            if (r < 0) break
            n += r
        }
        return n
    }

    private fun copyLimited(input: InputStream, out: ByteArrayOutputStream, alreadyRead: Long, max: Long) {
        val buffer = ByteArray(64 * 1024)
        var total = alreadyRead
        if (total > max) throw ArchiveReader.Rejected(UnsupportedImport.TOO_LARGE)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) return
            total += n
            if (total > max) throw ArchiveReader.Rejected(UnsupportedImport.TOO_LARGE)
            out.write(buffer, 0, n)
        }
    }

    private class LimitedInputStream(input: InputStream, private val max: Long) : java.io.FilterInputStream(input) {
        private var count = 0L

        private fun add(n: Int): Int {
            if (n > 0) count += n
            if (count > max) throw ArchiveReader.Rejected(UnsupportedImport.TOO_LARGE)
            return n
        }

        override fun read(): Int = super.read().also { if (it >= 0) add(1) }

        override fun read(b: ByteArray, off: Int, len: Int): Int = add(super.read(b, off, len))
    }
}

/**
 * Semantic validation beyond "some line parses as a header": enough of the
 * file must look like a chat. A real 1-message chat is accepted; a 40-line
 * shopping list that happens to contain one date-like line is not.
 */
internal object StructureCheck {
    fun plausible(report: ImportReport): Boolean {
        val records = report.recognisedRecords
        return records >= 1 && (records * 20 >= report.physicalLines || records >= 50)
    }
}
