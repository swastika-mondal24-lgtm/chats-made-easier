package io.github.swastikamondal24.chatsmadeeasier.core.parser

import io.github.swastikamondal24.chatsmadeeasier.core.model.DateOrder
import io.github.swastikamondal24.chatsmadeeasier.core.model.DateOrderSource
import io.github.swastikamondal24.chatsmadeeasier.core.model.ImportReport
import java.io.Reader

/**
 * Entry point of the parser module: turns the text of a WhatsApp export into
 * [io.github.swastikamondal24.chatsmadeeasier.core.model.RawMessage]s.
 *
 * It reads the text twice. Pass 1 ([FormatDetector]) learns the format, the date
 * order and the sender names for the whole file. Pass 2 ([RecordAssembler])
 * builds messages and streams them to the sink. Reading twice keeps memory flat
 * (no list of all lines), which matters for chats with hundreds of thousands of
 * messages on a phone.
 *
 * Pure Kotlin with no Android imports, so it runs and is tested on any JVM.
 */
object WhatsAppParser {
    /** Stored with every message so a future parser can find records an older version produced. */
    const val PARSER_VERSION = 1

    /** Longer lines are cut and their message is marked PARTIAL. */
    const val MAX_LINE_CHARS = 64 * 1024

    /** Longer messages are cut and marked PARTIAL. Stops one giant message exhausting memory. */
    const val MAX_MESSAGE_CHARS = 1_000_000

    const val PROGRESS_INTERVAL = 1_000

    /**
     * @param openText opens the export from the start. Called once per pass, so it
     *   must return a fresh Reader each time. Each Reader is closed by the parser.
     * @param sink receives messages in file order. Called only for [ParseOutcome.Success].
     * @param dateOrderOverride the user's answer after [ParseOutcome.NeedsDateOrder].
     *   It is used only when the file itself cannot decide.
     * @param checkCancelled called regularly; throw from it (for example a
     *   CancellationException) to stop parsing.
     * @param onSendersKnown if given, the parser makes one extra pass before
     *   sending any message, collecting exactly the senders it will report, and
     *   calls this with them. Masking needs every participant's name before the
     *   first message (a name mentioned early must be recognised). The pass 1
     *   name counts are not enough: they also count text before ": " in message
     *   bodies, which is only resolved once the whole file has been seen.
     */
    fun parse(
        openText: () -> Reader,
        sink: MessageSink,
        dateOrderOverride: DateOrder? = null,
        progress: ProgressListener = ProgressListener { _, _ -> },
        checkCancelled: () -> Unit = {},
        onSendersKnown: ((Set<String>) -> Unit)? = null
    ): ParseOutcome {
        val detector = FormatDetector()
        readLines(openText, pass = 1, progress, checkCancelled) { line, _ -> detector.accept(line.text) }

        val found = when (val detection = detector.result()) {
            is Detection.Failed -> return ParseOutcome.Unsupported(detection.reason)
            is Detection.Found -> detection
        }
        val (order, source) = when (val evidence = found.dateOrder) {
            is DateOrderEvidence.Decided -> evidence.order to DateOrderSource.INFERRED_FROM_FILE

            is DateOrderEvidence.Conflicting -> return ParseOutcome.Unsupported(
                UnsupportedReason.CONFLICTING_DATE_ORDER
            )

            is DateOrderEvidence.Undecided ->
                (dateOrderOverride ?: return ParseOutcome.NeedsDateOrder(evidence.preview)) to
                    DateOrderSource.CONFIRMED_BY_USER
        }

        var recordPass = 2
        if (onSendersKnown != null) {
            val senders = LinkedHashSet<String>()
            val collector = RecordAssembler(found.style, order, found.senders) { m -> m.sender?.let { senders += it } }
            readLines(openText, pass = 2, progress, checkCancelled) { line, number -> collector.accept(line, number) }
            collector.finish()
            onSendersKnown(senders)
            recordPass = 3
        }
        val assembler = RecordAssembler(found.style, order, found.senders, sink)
        readLines(openText, pass = recordPass, progress, checkCancelled) { line, number ->
            assembler.accept(line, number)
        }
        val counts = assembler.finish()
        return ParseOutcome.Success(
            ImportReport(
                physicalLines = counts.physicalLines,
                recognisedRecords = counts.recognised,
                ambiguousRecords = counts.ambiguous,
                failedRecords = counts.failed,
                orphanLines = counts.orphans,
                firstMessageAt = counts.earliest,
                lastMessageAt = counts.latest,
                exportFormat = found.style.format,
                clockFormat = found.clock,
                dateOrder = order,
                dateOrderSource = source,
                parserVersion = PARSER_VERSION
            )
        )
    }

    // `inline` copies this function's body into each caller, so the lambda costs
    // nothing per line (like a C++ template taking a functor).
    private inline fun readLines(
        openText: () -> Reader,
        pass: Int,
        progress: ProgressListener,
        checkCancelled: () -> Unit,
        onLine: (BoundedLineReader.Line, Int) -> Unit
    ) {
        checkCancelled()
        // `use` closes the Reader even if an exception is thrown: Python's `with open(...)`.
        openText().use { reader ->
            val lines = BoundedLineReader(reader, MAX_LINE_CHARS)
            var number = 0
            while (true) {
                val line = lines.next() ?: break
                number++
                onLine(line, number)
                if (number % PROGRESS_INTERVAL == 0) {
                    checkCancelled()
                    progress.onProgress(number, pass)
                }
            }
            progress.onProgress(number, pass)
        }
    }
}
