package io.github.swastikamondal24.chatsmadeeasier.core.parser

import io.github.swastikamondal24.chatsmadeeasier.core.model.DateOrder
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import io.github.swastikamondal24.chatsmadeeasier.core.model.ParseStatus
import io.github.swastikamondal24.chatsmadeeasier.core.model.RawMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.TimestampPrecision
import java.time.LocalDateTime

/**
 * Pass 2: a line-by-line state machine that groups lines into messages.
 *
 * Each line is one of:
 * - a header with a sender ("Asha: hi"): starts a new message;
 * - a header with no sender that matches a known notice ("Asha left"): starts a system record;
 * - a header with no sender that matches nothing: *tentative*, decided later (below);
 * - a header whose date is impossible (31/02): counted as failed, its text kept as
 *   part of the message before it, which is marked AMBIGUOUS (or an orphan line
 *   if no message has started yet);
 * - anything else: a continuation line of the message before it.
 *
 * Tentative lines exist because a user can type text that looks like a header
 * ("12/03/26, 10:00 - meet at gate") inside a multi-line message. We wait for the
 * next certain header, then look at the times either side. If the tentative time
 * sits between them, it is probably a real record we cannot classify (UNKNOWN,
 * AMBIGUOUS). If it is out of order, it is probably typed text, so it is joined to
 * the message before it.
 *
 * The message under construction ([current]) is held back until the next certain
 * header, because a tentative line may still be joined to it.
 */
internal class RecordAssembler(
    private val style: HeaderStyle,
    private val order: DateOrder,
    private val senders: SenderDirectory,
    private val sink: MessageSink
) {
    class Counts(
        val physicalLines: Int,
        val recognised: Int,
        val ambiguous: Int,
        val failed: Int,
        val orphans: Int,
        val earliest: LocalDateTime?,
        val latest: LocalDateTime?
    )

    /** A message being built. Mutable on purpose: lines are appended to it. */
    private class Draft(
        val firstLine: Int,
        val dateTime: LocalDateTime,
        val precision: TimestampPrecision,
        val sender: String?,
        val kind: MessageKind,
        firstText: String,
        /** The header text before the message, kept so a tentative line can be rejoined unchanged. */
        val headerText: String,
        val tentative: Boolean = false
    ) {
        val text = StringBuilder(firstText)
        var lastLine = firstLine
        var ambiguous = false
        var partial = false

        fun append(piece: String, lineNumber: Int, truncated: Boolean) {
            val room = WhatsAppParser.MAX_MESSAGE_CHARS - text.length - 1
            if (room <= 0) {
                partial = true
            } else {
                text.append('\n')
                if (piece.length > room) {
                    text.append(piece, 0, room)
                    partial = true
                } else {
                    text.append(piece)
                }
            }
            if (truncated) partial = true
            lastLine = lineNumber
        }
    }

    private var current: Draft? = null
    private val pending = ArrayList<Draft>()
    private var sequence = 0L

    private var physicalLines = 0
    private var recognised = 0
    private var ambiguousCount = 0
    private var failed = 0
    private var orphans = 0
    private var earliest: LocalDateTime? = null
    private var latest: LocalDateTime? = null

    fun accept(line: BoundedLineReader.Line, number: Int) {
        physicalLines++
        val text = line.text
        val header = HeaderGrammar.match(text)?.takeIf { style.matches(it) }
        if (header == null) {
            appendContinuation(text, number, line.truncated, markAmbiguous = false)
            return
        }
        val time = TimestampParser.toDateTime(header, order)
        if (time == null) {
            // Before the first message there is nothing to attach it to, so it is
            // an orphan line. Counting it as failed too would count one line twice.
            if (current != null || pending.isNotEmpty()) failed++
            appendContinuation(text, number, line.truncated, markAmbiguous = true)
            return
        }
        val precision = if (header.second2 != null) TimestampPrecision.SECOND else TimestampPrecision.MINUTE
        val headerText = text.substring(0, header.restStart)
        val rest = text.substring(header.restStart)

        fun draft(sender: String?, kind: MessageKind, body: String, tentative: Boolean = false) =
            Draft(number, time, precision, sender, kind, body, headerText, tentative).also {
                if (line.truncated) it.partial = true
            }

        val wholeLineNotice = MessageClassifier.systemKindOfWholeLine(rest)
        val split = if (wholeLineNotice == null) senders.split(rest) else null
        val sender = split?.first?.let(MessageClassifier::cleanName)?.ifBlank { null }
        when {
            split != null && sender != null -> {
                val c = MessageClassifier.classifyWithSender(split.second)
                confirmed(draft(if (c.keepsSender) sender else null, c.kind, c.text))
            }

            else -> {
                val kind = wholeLineNotice ?: MessageClassifier.systemKind(rest)
                if (kind != null) {
                    confirmed(draft(null, kind, rest))
                } else {
                    pending.add(draft(null, MessageKind.UNKNOWN, rest, tentative = true))
                }
            }
        }
    }

    fun finish(): Counts {
        resolvePending(next = null)
        emit(current)
        current = null
        return Counts(physicalLines, recognised, ambiguousCount, failed, orphans, earliest, latest)
    }

    private fun appendContinuation(text: String, number: Int, truncated: Boolean, markAmbiguous: Boolean) {
        val target = pending.lastOrNull() ?: current
        if (target == null) {
            // Before the first message: nothing to attach it to.
            if (text.isNotBlank()) orphans++
            return
        }
        target.append(text, number, truncated)
        if (markAmbiguous) target.ambiguous = true
    }

    private fun confirmed(draft: Draft) {
        resolvePending(next = draft.dateTime)
        emit(current)
        current = draft
    }

    private fun resolvePending(next: LocalDateTime?) {
        for (t in pending) {
            val target = current
            val afterPrevious = target == null || !t.dateTime.isBefore(target.dateTime)
            val beforeNext = next == null || !t.dateTime.isAfter(next)
            if (target != null && !(afterPrevious && beforeNext)) {
                // Out of order: typed text. Rejoin the whole original line.
                target.append(t.headerText + t.text, t.firstLine, truncated = t.partial)
                target.lastLine = t.lastLine
                target.ambiguous = target.ambiguous || t.ambiguous
            } else {
                emit(target)
                current = t
            }
        }
        pending.clear()
    }

    private fun emit(draft: Draft?) {
        if (draft == null) return
        val rawText = draft.text.toString()
        val text = if (draft.kind == MessageKind.TEXT) MessageClassifier.stripEditedMark(rawText) else rawText
        val status = when {
            draft.ambiguous || draft.tentative -> ParseStatus.AMBIGUOUS
            draft.partial -> ParseStatus.PARTIAL
            else -> ParseStatus.VALID
        }
        sink.accept(
            RawMessage(
                sequence = sequence++,
                dateTime = draft.dateTime,
                precision = draft.precision,
                sender = draft.sender,
                text = text,
                kind = draft.kind,
                sourceLines = draft.firstLine..draft.lastLine,
                parseStatus = status
            )
        )
        recognised++
        if (status == ParseStatus.AMBIGUOUS) ambiguousCount++
        val e = earliest
        val l = latest
        if (e == null || draft.dateTime < e) earliest = draft.dateTime
        if (l == null || draft.dateTime > l) latest = draft.dateTime
    }
}
