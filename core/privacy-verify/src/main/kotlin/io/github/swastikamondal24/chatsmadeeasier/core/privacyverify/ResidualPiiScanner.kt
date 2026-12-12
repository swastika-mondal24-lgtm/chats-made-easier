package io.github.swastikamondal24.chatsmadeeasier.core.privacyverify

import io.github.swastikamondal24.chatsmadeeasier.core.model.MaskedMessage
import java.util.concurrent.CancellationException

/**
 * The second, independent privacy check (Phase 1, step 6; ADR 0011). It reads
 * text the masking engine has already processed and reports anything that
 * still looks private. It never changes text: fixing a finding is the review
 * screen's job (step 9), followed by a fresh scan.
 *
 * Independent means: no code shared with :core:privacy (Gradle stops the
 * import), its own normaliser, and different methods where step 5 has blind
 * spots (number words, look-alike digits, split messages, link contents,
 * lower-case and stretched names, leftover context words). The first
 * engine's knowledge reaches it only through [KnownValues] and the alias
 * positions in [AliasSpan].
 *
 * Fail-closed: any exception (or a stack overflow) becomes [ScanResult.Failed],
 * which no caller may treat as Passed. A cancellation requested through
 * [isCancelled] becomes [ScanResult.Cancelled]. A coroutine CancellationException
 * is rethrown, never swallowed, so structured cancellation keeps working.
 *
 * Thread safety: an instance holds no mutable state; one can scan many
 * messages, from several threads.
 */
class ResidualPiiScanner internal constructor(
    private val knownValues: KnownValues,
    private val policy: ResidualRiskPolicy,
    private val limits: ScanLimits,
    private val isCancelled: () -> Boolean,
    private val detectors: List<ResidualDetector>
) {
    /**
     * @param isCancelled checked between detectors and between messages; return
     *   true to stop. A function parameter keeps this module free of coroutines.
     */
    constructor(
        knownValues: KnownValues = KnownValues.EMPTY,
        policy: ResidualRiskPolicy = ResidualRiskPolicy.IMPORT,
        limits: ScanLimits = ScanLimits(),
        isCancelled: () -> Boolean = { false }
    ) : this(knownValues, policy, limits, isCancelled, defaultDetectors(knownValues))

    /**
     * Scans one piece of masked text.
     *
     * @param aliases where the masking engine put its aliases in [text]. Only
     *   these are trusted; alias-shaped text elsewhere is a finding.
     * @param sequence the message's sequence, used in finding ids; null for free text.
     */
    fun scan(text: String, aliases: List<AliasSpan> = emptyList(), sequence: Long? = null): ScanResult =
        guarded(sequence) {
            val prepared = prepare(text, aliases, sequence)
            when (prepared) {
                is Prepared.Done -> prepared.result
                is Prepared.Ready -> runDetectors(prepared, sequence)?.let { decide(it) } ?: ScanResult.Cancelled
            }
        }

    /** Scans a stored message. The sender alias is not part of the text and is not scanned. */
    fun verify(message: MaskedMessage, aliases: List<AliasSpan>): ScanResult =
        scan(message.maskedText, aliases, message.sequence)

    /**
     * Scans a whole conversation in order: every message on its own, plus the
     * cross-message check over neighbouring messages. Stops early, with
     * [ConversationScan.completed] false, if [isCancelled] turns true; messages
     * not reached have no result and must not be marked MASKED.
     */
    fun scanConversation(messages: List<ScanMessage>): ConversationScan {
        val perMessage = ArrayList<Pair<ScanMessage, Any>>(messages.size)
        for (m in messages) {
            if (isCancelled()) return ConversationScan(finalise(perMessage), completed = false)
            val state: Any = try {
                when (val p = prepare(m.text, m.aliases, m.sequence)) {
                    is Prepared.Done -> p.result

                    is Prepared.Ready -> runDetectors(p, m.sequence)
                        ?: return ConversationScan(finalise(perMessage), completed = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ScanResult.Failed(m.sequence, e.javaClass.simpleName)
            } catch (e: StackOverflowError) {
                ScanResult.Failed(m.sequence, e.javaClass.simpleName)
            }
            perMessage += m to state
        }
        // Cross-message pass over the messages that were scanned normally.
        val ready = perMessage.mapIndexedNotNull { index, (m, s) ->
            (s as? Collected)?.let { CrossMessageCheck.Item(index, m.senderKey, it.text) }
        }
        val extra = if (ready.isEmpty()) {
            emptyMap()
        } else {
            CrossMessageCheck.check(
                reindex(ready),
                limits.crossMessageWindow
            )
        }
        val byOriginalIndex = HashMap<Int, List<Hit>>()
        for ((k, v) in extra) byOriginalIndex[ready[k].index] = v
        val merged = perMessage.mapIndexed { index, (m, s) ->
            val hits = byOriginalIndex[index]
            if (s is Collected && hits != null) {
                m to s.plus(hits.map { toFinding(it, s.text, m.sequence, CrossMessageCheck.ID) })
            } else {
                m to s
            }
        }
        return ConversationScan(finalise(merged), completed = true)
    }

    override fun toString(): String = "ResidualPiiScanner(policy=$policy, detectors=${detectors.size})"

    // ---- internals -------------------------------------------------------

    private sealed interface Prepared {
        class Done(val result: ScanResult) : Prepared
        class Ready(val text: ScanText, val early: List<PrivacyFinding>) : Prepared
    }

    /** Findings collected for one message, before the policy decides. */
    private class Collected(val text: ScanText, val findings: List<PrivacyFinding>, val truncated: Boolean) {
        fun plus(more: List<PrivacyFinding>) = Collected(text, findings + more, truncated)
    }

    /** Checks size and alias metadata, then builds the scanner's own normalised text. */
    private fun prepare(text: String, aliases: List<AliasSpan>, sequence: Long?): Prepared {
        if (text.length > limits.maxChars) {
            val f = PrivacyFinding(
                id(sequence, "limits", 0), sequence, FindingCategory.UNSCANNABLE, Severity.CRITICAL, 0, text.length,
                1.0, "limits", FindingReason.INPUT_TOO_LONG
            )
            return Prepared.Done(ScanResult.Blocked(listOf(f)))
        }
        val early = ArrayList<PrivacyFinding>()
        val trusted = ArrayList<IntRange>()
        var lastEnd = -1
        for (a in aliases.sortedBy { it.start }) {
            // Provenance check: the alias must be exactly where the engine said, not overlapping another.
            val valid =
                a.end <= text.length && a.start >= lastEnd &&
                    text.regionMatches(a.start, a.alias.value, 0, a.alias.value.length) &&
                    a.end - a.start == a.alias.value.length
            if (valid) {
                trusted += a.start until a.end
                lastEnd = a.end
            } else {
                val s = a.start.coerceIn(0, text.length)
                val e = a.end.coerceIn(s, text.length)
                early += PrivacyFinding(
                    id(sequence, "provenance", s), sequence, FindingCategory.PLACEHOLDER, Severity.HIGH, s, e, 1.0,
                    "provenance", FindingReason.ALIAS_METADATA_MISMATCH
                )
            }
        }
        return Prepared.Ready(ScanText.of(text, trusted), early)
    }

    /** Runs every detector; null means cancelled. */
    private fun runDetectors(p: Prepared.Ready, sequence: Long?): Collected? {
        val findings = ArrayList<PrivacyFinding>(p.early)
        for (d in detectors) {
            if (isCancelled()) return null
            for (hit in d.detect(p.text)) findings += toFinding(hit, p.text, sequence, d.id)
        }
        return Collected(p.text, findings, truncated = false)
    }

    private fun toFinding(hit: Hit, text: ScanText, sequence: Long?, detectorId: String): PrivacyFinding {
        val start = text.originalStart(hit.start)
        val end = maxOf(start, text.originalEnd(hit.end))
        return PrivacyFinding(
            id(sequence, detectorId, start), sequence, hit.category, hit.severity, start, end, hit.confidence,
            detectorId, hit.reason
        )
    }

    private fun decide(c: Collected): ScanResult {
        val merged = mergeOverlaps(c.findings)
        val truncated = c.truncated || merged.size > limits.maxFindings
        val kept = if (merged.size > limits.maxFindings) {
            merged.sortedByDescending { it.severity }.take(limits.maxFindings).sortedBy { it.start }
        } else {
            merged
        }
        return policy.decide(kept, truncated)
    }

    private fun finalise(items: List<Pair<ScanMessage, Any>>): List<Pair<Long, ScanResult>> = items.map { (m, s) ->
        m.sequence to when (s) {
            is Collected -> try {
                decide(s)
            } catch (e: Exception) {
                ScanResult.Failed(m.sequence, e.javaClass.simpleName)
            }

            is ScanResult -> s

            else -> ScanResult.Failed(m.sequence, "IllegalState")
        }
    }

    private inline fun guarded(sequence: Long?, block: () -> ScanResult): ScanResult = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ScanResult.Failed(sequence, e.javaClass.simpleName)
    } catch (e: StackOverflowError) {
        // The one Error worth catching: a pathological message fails closed instead of crashing the import.
        ScanResult.Failed(sequence, e.javaClass.simpleName)
    }

    companion object {
        /** Version of the detectors and policies; raise it when a change could flag text differently (see PrivacySession.ENGINE_VERSION). */
        const val SCANNER_VERSION = 1

        internal fun defaultDetectors(known: KnownValues): List<ResidualDetector> = listOf(
            known.detector(),
            NumberRiskDetector,
            NumberWordDetector,
            ShapeDetectors.detector,
            UrlRiskDetector,
            ContextValueDetector,
            HonorificDetector,
            UntrustedPlaceholderDetector
        )

        private fun id(sequence: Long?, detector: String, start: Int) = "${sequence ?: "text"}:$detector:$start"

        /** Re-numbers items 0..n-1 so CrossMessageCheck's look-back uses list positions. */
        private fun reindex(items: List<CrossMessageCheck.Item>) =
            items.mapIndexed { i, it -> CrossMessageCheck.Item(i, it.senderKey, it.text) }

        /**
         * Overlapping findings become one: the most severe wins (then the most
         * confident, then the longest), stretched to cover the whole cluster,
         * so the review screen shows one box per risky region.
         */
        internal fun mergeOverlaps(findings: List<PrivacyFinding>): List<PrivacyFinding> {
            if (findings.size < 2) return findings
            val sorted = findings.sortedWith(compareBy({ it.start }, { -it.end }))
            val out = ArrayList<PrivacyFinding>()
            var cluster = ArrayList<PrivacyFinding>()
            var clusterEnd = -1
            fun flush() {
                if (cluster.isEmpty()) return
                val best = cluster.maxWith(compareBy({ it.severity }, { it.confidence }, { it.end - it.start }))
                val start = cluster.minOf { it.start }
                out += PrivacyFinding(
                    best.id, best.sequence, best.category, best.severity, start, clusterEnd, best.confidence,
                    best.detectorId, best.reason, best.recommendedAction
                )
                cluster = ArrayList()
            }
            for (f in sorted) {
                if (cluster.isNotEmpty() && f.start >= clusterEnd) flush()
                cluster += f
                clusterEnd = if (cluster.size == 1) f.end else maxOf(clusterEnd, f.end)
            }
            flush()
            return out
        }
    }
}

/** One message for [ResidualPiiScanner.scanConversation]. [senderKey] is the sender alias or any stable id. */
class ScanMessage(
    val sequence: Long,
    val senderKey: String?,
    val text: String,
    val aliases: List<AliasSpan> = emptyList()
) {
    override fun toString(): String = "ScanMessage(sequence=$sequence, <${text.length} chars>)"
}

/** Results in message order. [completed] is false when the scan was cancelled part-way. */
class ConversationScan(val results: List<Pair<Long, ScanResult>>, val completed: Boolean) {
    val passed: Int get() = results.count { it.second is ScanResult.Passed }
    val reviewRequired: Int get() = results.count { it.second is ScanResult.ReviewRequired }
    val blocked: Int get() = results.count { it.second is ScanResult.Blocked }
    val failed: Int get() = results.count { it.second is ScanResult.Failed }

    override fun toString(): String =
        "ConversationScan(passed=$passed, review=$reviewRequired, blocked=$blocked, failed=$failed, completed=$completed)"
}
