package io.github.swastikamondal24.chatsmadeeasier.core.ingestion

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.ChatId
import io.github.swastikamondal24.chatsmadeeasier.core.model.MaskedMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.PrivacyStatus
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.PiiType
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.PrivacySession
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.ReviewReason
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.AliasSpan
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.FindingCategory
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.FindingReason
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.PrivacyFinding
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.ResidualPiiScanner
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.ResidualRiskPolicy
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.ScanLimits
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.ScanMessage
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.ScanResult
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.Severity

/** Why the masking engine itself flagged a message (as opposed to the residual scanner). */
enum class EngineFlag {
    /** A name part belongs to more than one person; it got its own alias. */
    AMBIGUOUS_NAME,

    /** The message already contained text that looks like one of our aliases. */
    PLACEHOLDER_COLLISION,

    /** The sender was not known when masking started. */
    NEW_PARTICIPANT
}

/** One residual finding as the review screen shows it. Holds positions, never the text. */
class ReviewFinding internal constructor(
    /** Valid only for the revision it was read at; actions carry that revision. */
    val id: String,
    val category: FindingCategory,
    val severity: Severity,
    val reason: FindingReason,
    /** UTF-16 range in the masked text of the message. */
    val start: Int,
    val end: Int,
    val canMask: Boolean,
    val canMarkNotSensitive: Boolean,
    /** "Keep as it is" is allowed (step 13c): the text stays unmasked, by the person's choice. */
    val canKeepAsIs: Boolean,
    /** Other open findings with the same category and exactly the same text (for "Mask everywhere"). */
    val sameValueElsewhere: Int
) {
    override fun toString(): String = "ReviewFinding($id, $category, $severity, $reason)"
}

/** A message that still needs a decision. */
class ReviewItem internal constructor(
    val sequence: Long,
    val message: MaskedMessage,
    val findings: List<ReviewFinding>,
    val engineFlags: Set<EngineFlag>,
    /** Blocked findings can only be masked or the message left out. */
    val blocked: Boolean
) {
    override fun toString(): String = "ReviewItem($sequence, findings=${findings.size}, blocked=$blocked)"
}

/** A decision on the review screen. Every action names the revision it was made against. */
sealed interface ReviewAction {
    /** Replace the finding's text with an alias, through the masking engine's registry. */
    data class Mask(val sequence: Long, val findingId: String) : ReviewAction

    /** Mask this value in every open finding of the same category with exactly the same text. */
    data class MaskEverywhere(val sequence: Long, val findingId: String) : ReviewAction

    /** Leave the message out of analysis (it stays readable in the original view). */
    data class Exclude(val sequence: Long) : ReviewAction

    /** Leave out every message still waiting for a decision. The screen must confirm first. */
    data object ExcludeAllRemaining : ReviewAction

    /** The person says a lower-risk finding is not private. Allowed only by [ReviewPolicy]. */
    data class NotSensitive(val sequence: Long, val findingId: String) : ReviewAction

    /** The person checked an engine flag (for example an ambiguous name) and the masking is right. */
    data class ConfirmEngineFlags(val sequence: Long) : ReviewAction

    /**
     * Step 13c: keep the flagged text exactly as written, unmasked, in what
     * analysis reads and what is saved. The person's informed choice, for any
     * finding [ReviewPolicy.canKeepAsIs] allows; the screen asks again first
     * for passwords, card, bank and ID numbers. [everywhere]: also every other
     * open finding of the same category with exactly the same text.
     */
    data class KeepAsIs(val sequence: Long, val findingId: String, val everywhere: Boolean = false) : ReviewAction

    /** Undo the last action of this session. */
    data object Undo : ReviewAction
}

enum class Rejection {
    /** The screen acted on an older revision; reload and try again. */
    STALE_REVISION,
    UNKNOWN_MESSAGE,
    UNKNOWN_FINDING,

    /** The policy does not allow this (for example "not sensitive" on a phone number). */
    NOT_ALLOWED,

    /** This finding cannot be masked (the scan could not read the message, or it overlaps an alias). */
    CANNOT_MASK,
    NOTHING_TO_UNDO,

    /** The review was finished; start a new import to change it. */
    FINISHED
}

sealed interface ActionResult {
    data class Applied(val revision: Int, val changedMessages: Int) : ActionResult

    data class Rejected(val reason: Rejection) : ActionResult
}

/** What the person decided, in counts only. Stored with the import record later (9b). */
data class ReviewDecisions(
    val masked: Int,
    val excluded: Int,
    val markedNotSensitive: Int,
    val confirmedFlags: Int,
    /** Findings the person chose to keep as written (step 13c). */
    val keptAsIs: Int = 0
)

sealed interface FinishResult {
    /** The whole conversation was scanned again and every remaining message passed. */
    class Verified(val conversation: VerifiedConversation, val decisions: ReviewDecisions) : FinishResult

    /** The full re-check found messages that still need a decision (or new ones). */
    data class StillNeedsReview(val remaining: Int, val revision: Int) : FinishResult

    data class Rejected(val reason: Rejection) : FinishResult

    data object Cancelled : FinishResult
}

/**
 * The review policy, in one place so it can be read and tested.
 *
 * "Not sensitive" is a false-positive correction, not a bypass: only MEDIUM
 * findings, only categories where false alarms are common and harmless
 * (names, plain numbers, addresses, places), and never a value the engine
 * already knew was private. Blocked (CRITICAL) and HIGH findings, and every
 * phone, card, ID, bank, credential, email, payment or link finding, must be
 * masked or the message left out.
 */
object ReviewPolicy {
    private val dismissible = setOf(
        FindingCategory.NAME,
        FindingCategory.NUMBER,
        FindingCategory.ADDRESS,
        FindingCategory.LOCATION
    )
    private val neverDismissible = setOf(
        FindingReason.KNOWN_VALUE,
        FindingReason.KNOWN_NAME_FULL,
        FindingReason.UNTRUSTED_PLACEHOLDER,
        FindingReason.ALIAS_METADATA_MISMATCH,
        FindingReason.INPUT_TOO_LONG,
        FindingReason.TOO_MANY_FINDINGS
    )
    private val unmaskable = setOf(
        FindingReason.INPUT_TOO_LONG,
        FindingReason.TOO_MANY_FINDINGS,
        FindingReason.ALIAS_METADATA_MISMATCH
    )

    fun canMarkNotSensitive(f: PrivacyFinding): Boolean =
        f.severity == Severity.MEDIUM && f.category in dismissible && f.reason !in neverDismissible

    internal fun canMask(f: PrivacyFinding): Boolean =
        f.category != FindingCategory.UNSCANNABLE && f.reason !in unmaskable && f.end > f.start

    /**
     * "Keep as it is" (step 13c): anything that could be masked, except text
     * that looks like one of our tags. Kept, "PERSON_1" typed by a member
     * would later be shown as that member's name: a wrong answer, not a choice.
     * Secret categories are allowed but the screen must confirm first
     * ([needsConfirmToKeep]).
     */
    fun canKeepAsIs(f: PrivacyFinding): Boolean = canMask(f) &&
        f.category != FindingCategory.PLACEHOLDER &&
        f.reason != FindingReason.UNTRUSTED_PLACEHOLDER

    /** Passwords, OTPs, card, bank and ID numbers: keeping one as written needs a second, explicit yes. */
    fun needsConfirmToKeep(category: FindingCategory): Boolean = category in secretCategories

    /** Which alias family a masked finding gets. */
    internal fun typeFor(category: FindingCategory): PiiType = when (category) {
        FindingCategory.PHONE -> PiiType.PHONE
        FindingCategory.CARD -> PiiType.CARD
        FindingCategory.GOVERNMENT_ID -> PiiType.ID_NUMBER
        FindingCategory.BANK -> PiiType.BANK_ACCOUNT
        FindingCategory.CREDENTIAL -> PiiType.SECRET
        FindingCategory.EMAIL -> PiiType.EMAIL
        FindingCategory.PAYMENT -> PiiType.UPI
        FindingCategory.URL -> PiiType.URL
        FindingCategory.LOCATION -> PiiType.GPS
        FindingCategory.NAME -> PiiType.PERSON
        FindingCategory.ADDRESS -> PiiType.ADDRESS
        FindingCategory.NUMBER -> PiiType.LONG_NUMBER
        FindingCategory.PLACEHOLDER, FindingCategory.UNSCANNABLE -> PiiType.SECRET
    }

    /** Categories whose original text must stay covered on screen until the person asks. */
    internal val secretCategories = setOf(
        FindingCategory.CREDENTIAL,
        FindingCategory.CARD,
        FindingCategory.BANK,
        FindingCategory.GOVERNMENT_ID
    )
}

/**
 * Step 9: the person's review of a [PendingReview]. Mutable, but every change
 * is a typed [ReviewAction] bound to a [revision], and only [finish] can
 * produce a [VerifiedConversation], after scanning the whole conversation again.
 *
 * Design notes:
 * - Masking goes through the engine's registry ([PrivacySession.redact]), so
 *   aliases stay consistent and the new value becomes "known" to later scans.
 * - After each change the edited messages and [NEIGHBOURS] on each side are
 *   scanned again (masking can change what a cross-message check sees).
 *   [finish] scans everything, because a local re-check is not proof.
 * - Undo keeps only the messages an action changed, not a copy of the chat,
 *   so a 50,000-message review does not multiply memory.
 * - Thread-safe by a single lock; the screen calls it off the main thread.
 *
 * C++ analogy: a small transactional editor over an array of messages, with
 * an undo log of the slots each edit touched.
 */
class ReviewSession internal constructor(
    private val chatId: ChatId,
    base: List<MaskedMessage>,
    spans: Map<Long, List<AliasSpan>>,
    results: Map<Long, ScanResult>,
    engineReasons: Map<Long, Set<ReviewReason>>,
    private val session: PrivacySession,
    private val senders: Set<String>,
    private val scanLimits: ScanLimits,
    private val transcriptSha256: ByteArray,
    private val versions: ToolVersions,
    private val continuation: AliasContinuation?,
    /** Display-only view; updated with new aliases and covered messages. Never read by verification. */
    val display: LocalDisplay
) {
    private val lock = Any()
    private val messages: Array<MaskedMessage> = base.toTypedArray()
    private val index: Map<Long, Int> = messages.withIndex().associate { (i, m) -> m.sequence to i }
    private val spans: Array<List<AliasSpan>> = Array(messages.size) { spans[messages[it].sequence].orEmpty() }
    private val scans: Array<ScanResult> =
        Array(messages.size) { results[messages[it].sequence] ?: ScanResult.Failed(messages[it].sequence, "Missing") }
    private val engineFlags: Map<Int, Set<EngineFlag>> = engineReasons.mapNotNull { (seq, reasons) ->
        val i = index[seq] ?: return@mapNotNull null
        if (reasons.isEmpty()) null else i to reasons.map { EngineFlag.valueOf(it.name) }.toSet()
    }.toMap()

    private var excluded = HashSet<Int>()
    private var confirmed = HashSet<Int>()
    private var dismissed = HashSet<DismissKey>()

    /** The part of [dismissed] that came from "Keep as it is", counted apart from "not sensitive". */
    private var keptKeys = HashSet<DismissKey>()
    private var maskedCount = 0
    private val undo = ArrayDeque<UndoRecord>()
    private var finished = false
    private var scanner = newScanner()

    /** Changes with every applied action and every [finish] attempt. */
    var revision: Int = 0
        private set

    init {
        for (i in messages.indices) coverIfSecret(i)
    }

    /** Messages still needing a decision, in chat order. */
    fun items(): List<ReviewItem> = synchronized(lock) {
        val open = messages.indices.filter { isOpen(it) }
        val byValue = sameValueCounts(open)
        open.map { i -> itemAt(i, byValue) }
    }

    val remaining: Int get() = synchronized(lock) { messages.indices.count { isOpen(it) } }

    val excludedCount: Int get() = synchronized(lock) { excluded.size }

    val canUndo: Boolean get() = synchronized(lock) { undo.isNotEmpty() && !finished }

    /** Sequences of the messages currently left out. */
    fun excludedSequences(): Set<Long> = synchronized(lock) { excluded.map { messages[it].sequence }.toSet() }

    val decisions: ReviewDecisions
        get() = synchronized(lock) { currentDecisions() }

    private fun currentDecisions() =
        ReviewDecisions(maskedCount, excluded.size, dismissed.size - keptKeys.size, confirmed.size, keptKeys.size)

    /** The current masked text of every message (excluded ones too), for the masked and compare views. */
    fun currentMessages(): List<MaskedMessage> = synchronized(lock) { messages.toList() }

    fun isExcluded(sequence: Long): Boolean = synchronized(lock) { index[sequence]?.let { it in excluded } ?: false }

    fun apply(action: ReviewAction, expectedRevision: Int): ActionResult = synchronized(lock) {
        if (finished) return ActionResult.Rejected(Rejection.FINISHED)
        if (expectedRevision != revision) return ActionResult.Rejected(Rejection.STALE_REVISION)
        val result = when (action) {
            is ReviewAction.Mask -> mask(action.sequence, action.findingId, everywhere = false)
            is ReviewAction.MaskEverywhere -> mask(action.sequence, action.findingId, everywhere = true)
            is ReviewAction.Exclude -> exclude(listOfNotNull(index[action.sequence]))
            ReviewAction.ExcludeAllRemaining -> exclude(messages.indices.filter { isOpen(it) })
            is ReviewAction.NotSensitive -> notSensitive(action.sequence, action.findingId)
            is ReviewAction.ConfirmEngineFlags -> confirm(action.sequence)
            is ReviewAction.KeepAsIs -> keepAsIs(action.sequence, action.findingId, action.everywhere)
            ReviewAction.Undo -> undoLast()
        }
        if (result is ActionResult.Applied) revision++
        return if (result is ActionResult.Applied) result.copy(revision = revision) else result
    }

    /**
     * Scans the whole conversation again (excluded messages left out) and, if
     * every remaining message passes, returns the [VerifiedConversation].
     * [isCancelled] is polled by the scanner.
     */
    fun finish(expectedRevision: Int, isCancelled: () -> Boolean = { false }): FinishResult = synchronized(lock) {
        if (finished) return FinishResult.Rejected(Rejection.FINISHED)
        if (expectedRevision != revision) return FinishResult.Rejected(Rejection.STALE_REVISION)
        val kept = messages.indices.filter { it !in excluded }
        val full = ResidualPiiScanner(
            KnownValuesAdapter.build(session.tagMap(), senders),
            ResidualRiskPolicy.IMPORT,
            scanLimits,
            isCancelled
        ).scanConversation(kept.map { scanMessage(it) })
        if (!full.completed) return FinishResult.Cancelled
        val bySequence = full.results.toMap()
        for (i in kept) {
            scans[i] =
                bySequence[messages[i].sequence] ?: ScanResult.Failed(messages[i].sequence, "Missing")
        }
        for (i in kept) coverIfSecret(i)
        revision++
        val open = kept.count { isOpen(it) }
        if (open > 0) return FinishResult.StillNeedsReview(open, revision)

        val verified = kept.map { messages[it].copy(privacyStatus = PrivacyStatus.MASKED) }
        val tagMap = session.tagMap()
        val counts = kept.flatMap { effectiveFindings(it) }
            .groupingBy { it.category.name to it.severity.name }
            .eachCount()
            .map { (k, n) -> FindingCount(k.first, k.second, n) }
            .sortedWith(compareBy({ it.category }, { it.severity }))
        val digests = continuation?.let { c ->
            tagMap.entries.map { (alias, e) ->
                AliasDigest(alias, e.type.name, c.digest(e.type.name, e.key), AliasContinuation.CANONICAL_VERSION)
            }
        }.orEmpty()
        val decisions = currentDecisions()
        finished = true
        undo.clear()
        return FinishResult.Verified(
            VerifiedConversation(
                chatId,
                verified,
                excluded.size,
                transcriptSha256,
                versions,
                counts,
                digests,
                continuation,
                personApproved = decisions.markedNotSensitive + decisions.confirmedFlags + decisions.keptAsIs
            ),
            decisions
        )
    }

    // ---- actions --------------------------------------------------------

    private fun mask(sequence: Long, findingId: String, everywhere: Boolean): ActionResult {
        val i = index[sequence] ?: return ActionResult.Rejected(Rejection.UNKNOWN_MESSAGE)
        if (i in excluded) return ActionResult.Rejected(Rejection.UNKNOWN_FINDING)
        val target = effectiveFindings(i).firstOrNull { it.id == findingId }
            ?: return ActionResult.Rejected(Rejection.UNKNOWN_FINDING)
        if (!maskable(i, target)) return ActionResult.Rejected(Rejection.CANNOT_MASK)
        val value = messages[i].maskedText.substring(target.start, target.end)

        // Which (message, finding) pairs to mask: this one, or every open one with the same value.
        val work = LinkedHashMap<Int, MutableList<PrivacyFinding>>()
        work.getOrPut(i) { ArrayList() } += target
        if (everywhere) {
            for (j in messages.indices) {
                if (j in excluded) continue
                for (f in effectiveFindings(j)) {
                    if (f.category != target.category || !maskable(j, f)) continue
                    if (messages[j].maskedText.substring(f.start, f.end) != value) continue
                    val list = work.getOrPut(j) { ArrayList() }
                    if (list.none { it.start == f.start }) list += f
                }
            }
        }

        val record = UndoRecord(snapshotSets())
        val alias = session.redact(ReviewPolicy.typeFor(target.category), value)
        for ((j, findings) in work) {
            record.slots += Slot(j, messages[j], spans[j], scans[j])
            // Right to left, so earlier offsets stay valid while later spans are replaced.
            for (f in findings.sortedByDescending { it.start }) replace(j, f.start, f.end, alias)
            maskedCount++
        }
        display.update(session.tagMap())
        scanner = newScanner()
        rescanAround(work.keys)
        undo.addLast(record)
        trimUndo()
        return ActionResult.Applied(revision, work.size)
    }

    private fun exclude(targets: List<Int>): ActionResult {
        if (targets.isEmpty()) return ActionResult.Rejected(Rejection.UNKNOWN_MESSAGE)
        val record = UndoRecord(snapshotSets())
        excluded.addAll(targets)
        undo.addLast(record)
        trimUndo()
        return ActionResult.Applied(revision, targets.size)
    }

    private fun notSensitive(sequence: Long, findingId: String): ActionResult {
        val i = index[sequence] ?: return ActionResult.Rejected(Rejection.UNKNOWN_MESSAGE)
        val f = effectiveFindings(i).firstOrNull { it.id == findingId }
            ?: return ActionResult.Rejected(Rejection.UNKNOWN_FINDING)
        if (!ReviewPolicy.canMarkNotSensitive(f)) return ActionResult.Rejected(Rejection.NOT_ALLOWED)
        val record = UndoRecord(snapshotSets())
        dismissed.add(keyOf(i, f))
        undo.addLast(record)
        trimUndo()
        return ActionResult.Applied(revision, 1)
    }

    private fun keepAsIs(sequence: Long, findingId: String, everywhere: Boolean): ActionResult {
        val i = index[sequence] ?: return ActionResult.Rejected(Rejection.UNKNOWN_MESSAGE)
        if (i in excluded) return ActionResult.Rejected(Rejection.UNKNOWN_FINDING)
        val target = effectiveFindings(i).firstOrNull { it.id == findingId }
            ?: return ActionResult.Rejected(Rejection.UNKNOWN_FINDING)
        if (!ReviewPolicy.canKeepAsIs(target)) return ActionResult.Rejected(Rejection.NOT_ALLOWED)
        val key = keyOf(i, target)
        // Like "mask everywhere": the same category and exactly the same text in other open messages.
        val keys = LinkedHashSet<DismissKey>().apply { add(key) }
        if (everywhere) {
            for (j in messages.indices) {
                if (j == i || j in excluded) continue
                for (f in effectiveFindings(j)) {
                    if (f.category != target.category || !ReviewPolicy.canKeepAsIs(f)) continue
                    val k = keyOf(j, f)
                    if (k.value == key.value) keys += k
                }
            }
        }
        val record = UndoRecord(snapshotSets())
        dismissed.addAll(keys)
        keptKeys.addAll(keys)
        undo.addLast(record)
        trimUndo()
        return ActionResult.Applied(revision, keys.mapTo(HashSet()) { it.index }.size)
    }

    private fun confirm(sequence: Long): ActionResult {
        val i = index[sequence] ?: return ActionResult.Rejected(Rejection.UNKNOWN_MESSAGE)
        if (engineFlags[i].isNullOrEmpty()) return ActionResult.Rejected(Rejection.NOT_ALLOWED)
        val record = UndoRecord(snapshotSets())
        confirmed.add(i)
        undo.addLast(record)
        trimUndo()
        return ActionResult.Applied(revision, 1)
    }

    private fun undoLast(): ActionResult {
        val record = undo.removeLastOrNull() ?: return ActionResult.Rejected(Rejection.NOTHING_TO_UNDO)
        for (s in record.slots) {
            messages[s.index] = s.message
            spans[s.index] = s.spans
            scans[s.index] = s.scan
        }
        if (record.slots.isNotEmpty()) maskedCount -= record.slots.size
        excluded = record.sets.excluded
        confirmed = record.sets.confirmed
        dismissed = record.sets.dismissed
        keptKeys = record.sets.kept
        // The alias handed out by an undone mask stays in the registry, unused: harmless, and
        // re-masking the same value later gets the same alias back.
        return ActionResult.Applied(revision, record.slots.size)
    }

    // ---- helpers ----------------------------------------------------------

    private fun replace(i: Int, start: Int, end: Int, alias: Alias) {
        val m = messages[i]
        val text = m.maskedText
        val replacement = alias.value
        val delta = replacement.length - (end - start)
        val newText = text.substring(0, start) + replacement + text.substring(end)
        val shifted = spans[i].map { s ->
            if (s.start >= end) AliasSpan(s.alias, s.start + delta, s.end + delta) else s
        }
        spans[i] = (shifted + AliasSpan(alias, start, start + replacement.length)).sortedBy { it.start }
        messages[i] = m.copy(maskedText = newText)
    }

    private fun maskable(i: Int, f: PrivacyFinding): Boolean {
        if (!ReviewPolicy.canMask(f)) return false
        val text = messages[i].maskedText
        if (f.end > text.length || text.substring(f.start, f.end).isBlank()) return false
        // Never cut into an alias the engine placed: that would break its provenance.
        return spans[i].none { it.start < f.end && f.start < it.end }
    }

    private fun rescanAround(changed: Collection<Int>) {
        val window = sortedSetOf<Int>()
        for (i in changed) {
            for (j in (i - NEIGHBOURS).coerceAtLeast(0)..(i + NEIGHBOURS).coerceAtMost(messages.lastIndex)) {
                if (j !in excluded) window += j
            }
        }
        val scan = scanner.scanConversation(window.map { scanMessage(it) })
        val bySequence = scan.results.toMap()
        for (j in window) {
            bySequence[messages[j].sequence]?.let { scans[j] = it }
            coverIfSecret(j)
        }
    }

    private fun scanMessage(i: Int): ScanMessage =
        ScanMessage(messages[i].sequence, messages[i].senderAlias?.value, messages[i].maskedText, spans[i])

    private fun newScanner() =
        ResidualPiiScanner(KnownValuesAdapter.build(session.tagMap(), senders), ResidualRiskPolicy.IMPORT, scanLimits)

    /** Findings of message [i] minus those the person marked "not sensitive" or chose to keep as written. */
    private fun effectiveFindings(i: Int): List<PrivacyFinding> =
        scans[i].findings.filter { keyOf(i, it) !in dismissed }

    private fun decision(i: Int): ScanResult {
        val scan = scans[i]
        if (scan is ScanResult.Failed || scan is ScanResult.Cancelled) return scan
        val findings = effectiveFindings(i)
        val truncated = scan.findings.size >= scanLimits.maxFindings
        return ResidualRiskPolicy.IMPORT.decide(findings, truncated)
    }

    private fun isOpen(i: Int): Boolean {
        if (i in excluded) return false
        val unconfirmedFlags = !engineFlags[i].isNullOrEmpty() && i !in confirmed
        return decision(i) !is ScanResult.Passed || unconfirmedFlags
    }

    private fun itemAt(i: Int, byValue: Map<Pair<FindingCategory, String>, Int>): ReviewItem {
        val m = messages[i]
        val d = decision(i)
        val shown = effectiveFindings(i).filter { it.severity >= Severity.MEDIUM || d !is ScanResult.Passed }
        val findings = shown.map { f ->
            val value = if (f.end <= m.maskedText.length) m.maskedText.substring(f.start, f.end) else ""
            ReviewFinding(
                f.id,
                f.category,
                f.severity,
                f.reason,
                f.start,
                f.end,
                maskable(i, f),
                ReviewPolicy.canMarkNotSensitive(f),
                ReviewPolicy.canKeepAsIs(f),
                ((byValue[f.category to value] ?: 1) - 1).coerceAtLeast(0)
            )
        }
        val flags = if (i in confirmed) emptySet() else engineFlags[i].orEmpty()
        return ReviewItem(m.sequence, m, findings, flags, d is ScanResult.Blocked || d is ScanResult.Failed)
    }

    private fun sameValueCounts(open: List<Int>): Map<Pair<FindingCategory, String>, Int> {
        val counts = HashMap<Pair<FindingCategory, String>, Int>()
        for (i in open) {
            val text = messages[i].maskedText
            for (f in effectiveFindings(i)) {
                if (f.end > text.length) continue
                val k = f.category to text.substring(f.start, f.end)
                counts[k] = (counts[k] ?: 0) + 1
            }
        }
        return counts
    }

    private fun coverIfSecret(i: Int) {
        if (scans[i].findings.any { it.category in ReviewPolicy.secretCategories } || scans[i] is ScanResult.Failed) {
            display.cover(messages[i].sequence)
        }
    }

    private fun keyOf(i: Int, f: PrivacyFinding): DismissKey {
        val text = messages[i].maskedText
        val value = if (f.end <= text.length) text.substring(f.start, f.end) else ""
        return DismissKey(i, f.detectorId, f.category, value)
    }

    private fun snapshotSets() = Sets(HashSet(excluded), HashSet(confirmed), HashSet(dismissed), HashSet(keptKeys))

    private fun trimUndo() {
        while (undo.size > MAX_UNDO) undo.removeFirst()
    }

    /**
     * A "not sensitive" or "keep as it is" decision, matched by message,
     * detector, category and the exact text (positions shift).
     */
    private data class DismissKey(
        val index: Int,
        val detector: String,
        val category: FindingCategory,
        val value: String
    )

    private class Sets(
        val excluded: HashSet<Int>,
        val confirmed: HashSet<Int>,
        val dismissed: HashSet<DismissKey>,
        val kept: HashSet<DismissKey>
    )

    private class Slot(val index: Int, val message: MaskedMessage, val spans: List<AliasSpan>, val scan: ScanResult)

    private class UndoRecord(val sets: Sets) {
        val slots = ArrayList<Slot>()
    }

    override fun toString(): String = "ReviewSession(revision=$revision, finished=$finished)"

    companion object {
        /** Messages re-scanned on each side of an edit. The full scan at [finish] is the real check. */
        const val NEIGHBOURS = 5
        const val MAX_UNDO = 50
    }
}
