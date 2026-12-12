package io.github.swastikamondal24.chatsmadeeasier.speedtest

import android.os.Debug
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.IdentityVault
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportOptions
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportPipeline
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportResult
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportSource
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.VerifiedConversation
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.storage.ConversationStore
import io.github.swastikamondal24.chatsmadeeasier.core.storage.ConversationStore.Outcome
import io.github.swastikamondal24.chatsmadeeasier.core.storage.ResetResult
import io.github.swastikamondal24.chatsmadeeasier.core.storage.SaveResult
import io.github.swastikamondal24.chatsmadeeasier.core.storage.SaveTarget
import io.github.swastikamondal24.chatsmadeeasier.core.storage.SaveTicket
import io.github.swastikamondal24.chatsmadeeasier.core.storage.SavedChatStorage
import io.github.swastikamondal24.chatsmadeeasier.core.storage.StorageOpenResult
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The on-phone speed test (step 10, ADR 0016). Debug builds only.
 *
 * It runs the same code a real import and save run, on a [SyntheticChat], and
 * times each stage with a stopwatch:
 *
 * ```
 * per run (3 runs, median reported):
 *   prepare a new saved chat          (not timed: opening storage once)
 *   IMPORT      read + parse + mask + re-check, originals kept for the screen
 *   SAVE        write the checked chat, its digests and member names
 *   FIRST_PAGE  read the first 500 messages back, as the saved-chat screen does
 *   APPEND_*    a newer export (+[extra] messages): import, then save only the new ones
 *   DELETE      delete the chat
 * after all runs: delete the speed test's whole store (key and files)
 * ```
 *
 * Memory is sampled every 20 ms on a separate thread: the Java heap (where the
 * chat lives) and the native heap (where SQLCipher works).
 *
 * The store passed in must be [SavedChatStorage.forSpeedTest], never the
 * person's saved chats: the run ends by deleting everything in it.
 *
 * Why not Jetpack Macrobenchmark: it needs a separate module, a new library and
 * a computer connected over USB for every run. This needs only the phone. The
 * price is less precise numbers (no locked CPU clocks), which the median of 3
 * runs partly offsets.
 */
class SpeedTest(private val storage: SavedChatStorage, private val pipeline: ImportPipeline = ImportPipeline()) {
    private val store = ConversationStore(storage)

    enum class Stage(val label: String, val budgetMs: Long?) {
        IMPORT("Import and privacy check", 10_000),
        SAVE("Save", 5_000),
        FIRST_PAGE("Open saved chat (first 500)", 300),
        APPEND_IMPORT("Newer export: import", null),
        APPEND_SAVE("Newer export: save new only", null),
        DELETE("Delete chat", null)
    }

    class Report(
        val messages: Int,
        val runs: Int,
        /** Every run's time per stage, in milliseconds. */
        val times: Map<Stage, List<Long>>,
        val peakHeapMb: Long,
        val peakNativeMb: Long,
        /** Messages the privacy check flagged (left out, as "Leave out flagged" does). */
        val flagged: Int,
        /** Messages the newer export added (should equal the extra messages). */
        val appended: Int,
        /** Set when a stage did not work; the times before it are still reported. */
        val problem: String?
    ) {
        fun median(stage: Stage): Long? = times[stage]?.sorted()?.let { if (it.isEmpty()) null else it[it.size / 2] }

        /** Budgets are for the S24+ at 50,000 messages; at other sizes they are not judged. */
        val judged: Boolean get() = messages == FULL

        fun asText(header: List<String>): String = buildString {
            header.forEach { appendLine(it) }
            appendLine(
                "Messages: %,d (+%,d in the newer export), runs: %d, median shown".format(
                    messages,
                    extraFor(messages),
                    runs
                )
            )
            for (stage in Stage.entries) {
                val m = median(stage) ?: continue
                val verdict = stage.budgetMs?.takeIf { judged }?.let {
                    if (m <=
                        it
                    ) {
                        " OK (target $it)"
                    } else {
                        " MISSED (target $it)"
                    }
                }
                appendLine("%-30s %,7d ms%s   runs: %s".format(stage.label, m, verdict.orEmpty(), times[stage]))
            }
            val heapVerdict = if (judged) if (peakHeapMb <=
                HEAP_BUDGET_MB
            ) {
                " OK (target $HEAP_BUDGET_MB)"
            } else {
                " MISSED (target $HEAP_BUDGET_MB)"
            } else {
                ""
            }
            appendLine("Peak Java heap: $peakHeapMb MB$heapVerdict")
            appendLine("Peak native heap: $peakNativeMb MB")
            appendLine("Flagged and left out: $flagged; added by newer export: $appended")
            if (problem != null) appendLine("PROBLEM: $problem")
        }
    }

    /** A stage that did not produce what it should; the message names the stage and result type only. */
    private class Problem(message: String) : Exception(message, null, false, false)

    suspend fun run(
        messages: Int,
        runs: Int = 3,
        onProgress: (String) -> Unit = {
        }
    ): Report = withContext(Dispatchers.Default) {
        val extra = extraFor(messages)
        onProgress("Making a synthetic chat of %,d messages".format(messages))
        val first = SyntheticChat.bytes(messages)
        val newer = SyntheticChat.bytes(messages + extra)
        val times = Stage.entries.associateWith { mutableListOf<Long>() }
        var flagged = 0
        var appended = 0
        val memory = MemorySampler().apply { start() }
        var problem: String? = null
        try {
            if (storage.open(createIfMissing = true) !is StorageOpenResult.Opened) {
                throw Problem("speed-test storage could not be opened (needs a hardware-backed key)")
            }
            repeat(runs) { run ->
                // A clean start for each run, so one run's garbage is not collected inside the next one's timing.
                System.gc()
                onProgress("Run ${run + 1} of $runs: import")
                val ticket = ok(store.prepare(SaveTarget.NewChat), "prepare")
                val (conversation, names, left) = timed(times, Stage.IMPORT) { import(first, ticket) }
                flagged = left
                onProgress("Run ${run + 1} of $runs: save")
                val saved =
                    timed(times, Stage.SAVE) { saved(store.save(ticket, conversation, memberNames = names), "save") }
                onProgress("Run ${run + 1} of $runs: open")
                val page = timed(times, Stage.FIRST_PAGE) { ok(store.messages(saved.chatId, 0, PAGE), "first page") }
                if (page.size != minOf(PAGE, saved.added)) throw Problem("first page had ${page.size} messages")

                onProgress("Run ${run + 1} of $runs: newer export")
                val again = ok(store.prepare(SaveTarget.Existing(saved.chatId)), "prepare existing")
                val (longer, longerNames, _) = timed(times, Stage.APPEND_IMPORT) { import(newer, again) }
                val added = timed(times, Stage.APPEND_SAVE) {
                    saved(store.save(again, longer, memberNames = longerNames), "append")
                }
                appended = added.added

                onProgress("Run ${run + 1} of $runs: delete")
                val deleted = timed(times, Stage.DELETE) { ok(store.delete(saved.chatId), "delete") }
                if (!deleted) throw Problem("delete removed nothing")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Problem) {
            problem = e.message
        } finally {
            memory.stop()
            // Always remove the speed test's key and files, even after a problem.
            val reset = withContext(Dispatchers.IO) { storage.deleteAll() }
            if (reset !is ResetResult.Completed &&
                problem == null
            ) {
                problem = "speed-test storage not fully deleted: $reset"
            }
        }
        Report(messages, runs, times, memory.peakHeapMb, memory.peakNativeMb, flagged, appended, problem)
    }

    // A data class gives `val (a, b, c) = ...` destructuring, like unpacking a Python tuple.
    private data class Imported(val conversation: VerifiedConversation, val names: Map<Alias, String>, val flagged: Int)

    private fun import(bytes: ByteArray, ticket: SaveTicket): Imported {
        val source = object : ImportSource {
            override val reopenable = true

            override fun open(): InputStream = ByteArrayInputStream(bytes)
        }
        // keepOriginals: the app keeps them for the Original view, so the test pays for them too.
        return when (val r = pipeline.run(source, ticket.importOptions(ImportOptions(keepOriginals = true)))) {
            is ImportResult.Ready -> Imported(r.conversation, namesOf(r.conversation, r.identities), 0)

            is ImportResult.ReviewRequired -> {
                val kept = r.pending.excludeFlagged()
                Imported(kept, namesOf(kept, r.identities), r.pending.flaggedMessages)
            }

            else -> throw Problem("import ended as $r")
        }
    }

    /** Senders' display names only, as the app saves them (ADR 0015); nothing else from the vault. */
    private fun namesOf(conversation: VerifiedConversation, identities: IdentityVault): Map<Alias, String> =
        conversation.messages.mapNotNullTo(LinkedHashSet()) { it.senderAlias }
            .mapNotNull { alias -> identities.displayName(alias)?.let { alias to it } }
            .toMap()

    private fun <T> ok(outcome: Outcome<T>, what: String): T = when (outcome) {
        is Outcome.Ok -> outcome.value
        is Outcome.Error -> throw Problem("$what failed: ${outcome.error}")
    }

    private fun saved(result: SaveResult, what: String): SaveResult.Saved =
        result as? SaveResult.Saved ?: throw Problem("$what ended as $result")

    private inline fun <T> timed(times: Map<Stage, MutableList<Long>>, stage: Stage, block: () -> T): T {
        val start = System.nanoTime()
        val value = block()
        times.getValue(stage) += (System.nanoTime() - start) / 1_000_000
        return value
    }

    /** Samples memory on its own thread, so the stages being timed do not pay for it (beyond one thread waking). */
    private class MemorySampler {
        @Volatile private var running = true

        @Volatile var peakHeapMb = 0L
            private set

        @Volatile var peakNativeMb = 0L
            private set

        private val thread = Thread {
            val runtime = Runtime.getRuntime()
            while (running) {
                peakHeapMb = maxOf(peakHeapMb, (runtime.totalMemory() - runtime.freeMemory()) / MB)
                peakNativeMb = maxOf(peakNativeMb, Debug.getNativeHeapAllocatedSize() / MB)
                try {
                    Thread.sleep(20)
                } catch (_: InterruptedException) {
                    return@Thread
                }
            }
        }.apply { isDaemon = true }

        fun start() = thread.start()

        fun stop() {
            running = false
            thread.interrupt()
        }
    }

    companion object {
        const val FULL = 50_000
        const val QUICK = 5_000
        const val PAGE = 500
        const val HEAP_BUDGET_MB = 256L
        private const val MB = 1024L * 1024

        /** The newer export adds 2% (1,000 at 50k), like a few days of new messages. */
        fun extraFor(messages: Int): Int = maxOf(10, messages / 50)
    }
}
