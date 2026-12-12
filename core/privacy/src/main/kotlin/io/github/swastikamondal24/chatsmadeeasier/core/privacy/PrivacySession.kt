package io.github.swastikamondal24.chatsmadeeasier.core.privacy

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.ChatId
import io.github.swastikamondal24.chatsmadeeasier.core.model.MaskedMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageId
import io.github.swastikamondal24.chatsmadeeasier.core.model.PrivacyStatus
import io.github.swastikamondal24.chatsmadeeasier.core.model.RawMessage
import java.util.concurrent.CancellationException

/**
 * Masks one conversation. The only place a [RawMessage] becomes a [MaskedMessage].
 *
 * For each piece of text:
 * 1. Build the folded detection copy ([DetectionText]).
 * 2. Find text that already looks like one of our aliases. If we issued it, keep
 *    it (so masking twice changes nothing); otherwise escape it ("PERSON_1"
 *    becomes "PERSON-1") so a reader cannot mistake it for a real alias.
 * 3. Run every detector on the same copy; keep only categories the policy masks.
 * 4. Resolve overlaps ([ConflictResolver]).
 * 5. Replace each span, mapped back to original positions, with its alias.
 *
 * Masking is idempotent for a fixed session: mask(mask(x)) == mask(x).
 *
 * Callers should build [participants] from every sender before masking the first
 * message (step 7 collects them in the parser's first pass). A sender that turns up
 * later is added, and its message flagged, because earlier messages may have
 * mentioned the name before we knew it.
 */
class PrivacySession(
    val chatId: ChatId,
    participants: ParticipantDirectory,
    val policy: PrivacyPolicy = PrivacyPolicy.STANDARD,
    private val registry: IdentityRegistry = IdentityRegistry(),
    private val detectors: List<PiiDetector> = DEFAULT_DETECTORS
) {
    var participants: ParticipantDirectory = participants
        private set

    private val placeholder = Regex("\\b(?:" + PiiType.PREFIXES.joinToString("|") + ")_[1-9][0-9]{0,5}\\b")

    /** Masks one message. Never throws (except cancellation); failure is reported as [MaskOutcome.Failed]. */
    fun mask(message: RawMessage, parserVersion: Int): MaskOutcome = try {
        val reasons = LinkedHashSet<ReviewReason>()
        val senderAlias = message.sender?.let { aliasForSender(it, reasons) }
        val result = maskText(message.text)
        reasons += result.reviewReasons
        val masked = MaskedMessage(
            id = MessageId.random(),
            chatId = chatId,
            sequence = message.sequence,
            dateTime = message.dateTime,
            precision = message.precision,
            senderAlias = senderAlias,
            maskedText = result.text,
            kind = message.kind,
            sourceLines = message.sourceLines,
            parseStatus = message.parseStatus,
            privacyStatus = if (reasons.isEmpty()) PrivacyStatus.MASKED else PrivacyStatus.REVIEW_REQUIRED,
            parserVersion = parserVersion
        )
        MaskOutcome.Masked(masked, result.spans, reasons)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MaskOutcome.Failed(message.sequence, e.javaClass.simpleName)
    } catch (e: StackOverflowError) {
        // The one Error worth catching: a pathological message must fail closed, not crash the import.
        MaskOutcome.Failed(message.sequence, e.javaClass.simpleName)
    }

    /** Masks free text with this chat's aliases: a message body, or the chat's title. */
    fun maskText(text: String): MaskResult {
        val input = DetectionText.of(text)
        val folded = input.folded
        val reasons = LinkedHashSet<ReviewReason>()

        // Step 2: existing alias-like tokens are reserved; nothing else may overlap them.
        val reserved = placeholder.findAll(folded).map { it.range.first until it.range.last + 1 }.toList()

        // Step 3: every detector, same input, then the policy.
        val detectionInput = DetectionInput(input, participants)
        val detections = detectors.asSequence()
            .flatMap { it.detect(detectionInput) }
            .filter { policy.masks(it.type) }
            .filter { d -> reserved.none { r -> d.start < r.last + 1 && r.first < d.end } }
            .toList()

        // Step 4.
        val spans = ConflictResolver.resolve(detections, folded)

        // Step 5: rebuild the original text with replacements, left to right.
        // An edit with a non-null type is an alias; its output position is recorded
        // while the text is rebuilt, so MaskedSpan can say where the alias landed.
        class Edit(val start: Int, val end: Int, val replacement: String, val span: ResolvedSpan?, val alias: Alias?)
        val edits = ArrayList<Edit>()
        for (r in reserved) {
            val token = folded.substring(r.first, r.last + 1)
            val start = input.originalStart(r.first)
            val end = input.originalEnd(r.last + 1)
            if (registry.isIssued(token)) {
                reasons += ReviewReason.PLACEHOLDER_COLLISION
            } else {
                edits += Edit(start, end, token.replace('_', '-'), null, null)
            }
        }
        for (s in spans) {
            val start = input.originalStart(s.start)
            val end = input.originalEnd(s.end)
            val alias = registry.aliasFor(s.type, s.key, text.substring(start, end))
            edits += Edit(start, end, alias.value, s, alias)
            if (DetectionReason.AMBIGUOUS_NAME in s.reasons) reasons += ReviewReason.AMBIGUOUS_NAME
        }
        edits.sortBy { it.start }
        val out = StringBuilder(text.length)
        val masked = ArrayList<MaskedSpan>()
        var cursor = 0
        for (e in edits) {
            out.append(text, cursor, e.start)
            val outputStart = out.length
            out.append(e.replacement)
            if (e.span != null && e.alias != null) {
                masked += MaskedSpan(e.span.type, e.alias, e.start, e.end, e.span.confidence, outputStart, out.length)
            }
            cursor = e.end
        }
        out.append(text, cursor, text.length)
        return MaskResult(out.toString(), masked, reasons)
    }

    /** A snapshot of alias to real value, for on-screen restoration or encrypted storage. */
    fun tagMap(): TagMap = registry.snapshot()

    /**
     * Step 9 review: the person asked to mask [value], which the engine missed
     * and the residual scanner flagged. Goes through the same registry and
     * canonical keys as automatic masking, so the same value always gets the
     * same alias (a phone written two ways is still one PHONE_n), and it is
     * added to the tag map so later scans treat it as a known value.
     */
    fun redact(type: PiiType, value: String): Alias {
        require(value.isNotBlank()) { "nothing to redact" }
        val folded = DetectionText.of(value).folded
        val key = Canonicalizer.key(type, folded).ifEmpty { folded }
        return registry.aliasFor(type, key, value)
    }

    private fun aliasForSender(sender: String, reasons: MutableSet<ReviewReason>): Alias {
        val key = participants.keyForSender(sender) ?: run {
            participants = participants.withParticipant(sender)
            reasons += ReviewReason.NEW_PARTICIPANT
            participants.keyForSender(sender)
        } ?: Canonicalizer.name(DetectionText.of(sender).folded).ifEmpty { "sender:$sender" }
        return registry.aliasFor(PiiType.PERSON, key, sender)
    }

    override fun toString(): String = "PrivacySession(chatId=$chatId, aliases=${registry.size})"

    companion object {
        /**
         * Version of the masking rules. Raise it whenever a change could mask
         * text differently; stored chats record it, so older ones can be marked
         * for re-checking (step 8b).
         */
        const val ENGINE_VERSION = 1

        /** Detector order does not matter: all run, then the resolver decides. */
        val DEFAULT_DETECTORS: List<PiiDetector> = listOf(
            RuleDetector("structured", StructuredRules.ALL),
            RuleDetector("contextual", ContextualRules.ALL),
            NameDetector,
            LongNumberDetector
        )
    }
}
