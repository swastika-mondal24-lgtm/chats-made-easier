package io.github.swastikamondal24.chatsmadeeasier.importing

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisInput
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.ChatStats
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.VerifiedWhenSaved
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportOptions
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.VerifiedConversation
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.ChatId
import io.github.swastikamondal24.chatsmadeeasier.core.storage.ConversationStore
import io.github.swastikamondal24.chatsmadeeasier.core.storage.ConversationStore.Outcome
import io.github.swastikamondal24.chatsmadeeasier.core.storage.ResetResult
import io.github.swastikamondal24.chatsmadeeasier.core.storage.SavePreview
import io.github.swastikamondal24.chatsmadeeasier.core.storage.SaveResult
import io.github.swastikamondal24.chatsmadeeasier.core.storage.SaveTarget
import io.github.swastikamondal24.chatsmadeeasier.core.storage.SaveTicket
import io.github.swastikamondal24.chatsmadeeasier.core.storage.SavedChatStorage
import io.github.swastikamondal24.chatsmadeeasier.core.storage.StorageOpenResult
import io.github.swastikamondal24.chatsmadeeasier.core.storage.StorageProblem
import io.github.swastikamondal24.chatsmadeeasier.core.storage.StoreError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * [ChatShelf] over the encrypted storage from step 8. The only app file that
 * touches :core:storage; it translates storage results into the app's own
 * types, so screens never see a ticket, a database error or a key problem code.
 */
class StoreShelf(private val storage: SavedChatStorage) : ChatShelf {
    private val store = ConversationStore(storage)

    override val available = true

    private class Prepared(override val destination: Destination, val ticket: SaveTicket) : PreparedSave {
        override fun optionsFor(base: ImportOptions): ImportOptions = ticket.importOptions(base)

        override fun toString(): String = "Prepared($destination)"
    }

    override suspend fun open(create: Boolean): ShelfOpen = when (val r = storage.open(createIfMissing = create)) {
        is StorageOpenResult.Opened -> ShelfOpen.Ready
        StorageOpenResult.NotCreated -> ShelfOpen.NotCreated
        is StorageOpenResult.Unavailable -> ShelfOpen.Problem(problemOf(r.problem))
    }

    override suspend fun chats(): Flow<List<SavedChatSummary>>? = when (val r = store.conversations()) {
        is Outcome.Error -> null

        is Outcome.Ok ->
            r.value
                .map { list ->
                    list.map { c ->
                        val names = (store.memberNames(c.chatId) as? Outcome.Ok)?.value.orEmpty()
                        SavedChatSummary(
                            c.chatId,
                            titleOf(names, c.maskedTitle),
                            c.updatedAt,
                            c.messageCount,
                            c.participantCount,
                            c.needsReverification
                        )
                    }
                }
                // The database can be closed under the collector (delete all); end the list quietly.
                .catch { emit(emptyList()) }
    }

    override suspend fun prepare(destination: Destination): PrepareResult {
        val target = when (destination) {
            Destination.JustLook -> return PrepareResult.Failed(SaveFailure.FAILED)
            Destination.NewChat -> SaveTarget.NewChat
            is Destination.Existing -> SaveTarget.Existing(destination.chatId)
        }
        when (val opened = open(create = true)) {
            is ShelfOpen.Problem -> return PrepareResult.Unavailable(opened.problem)
            else -> Unit
        }
        return when (val r = store.prepare(target)) {
            is Outcome.Ok -> PrepareResult.Ready(Prepared(destination, r.value))
            is Outcome.Error -> PrepareResult.Failed(failureOf(r.error))
        }
    }

    override suspend fun preview(prepared: PreparedSave, conversation: VerifiedConversation): PlanResult {
        val ticket = (prepared as? Prepared)?.ticket ?: return PlanResult.Failed(SaveFailure.FAILED)
        return when (val r = store.preview(ticket, conversation)) {
            is Outcome.Ok -> PlanResult.Ok(planOf(r.value))
            is Outcome.Error -> PlanResult.Failed(failureOf(r.error))
        }
    }

    override suspend fun save(
        prepared: PreparedSave,
        conversation: VerifiedConversation,
        replace: Boolean,
        memberNames: Map<Alias, String>
    ): SaveOutcome {
        val ticket = (prepared as? Prepared)?.ticket ?: return SaveOutcome.Failed(SaveFailure.FAILED)
        return when (val r = store.save(ticket, conversation, replace, memberNames)) {
            is SaveResult.Saved -> SaveOutcome.Saved(r.chatId, r.added, r.matched, r.replaced)
            is SaveResult.NotSaved -> SaveOutcome.NotSaved(planOf(r.preview))
            is SaveResult.Failed -> SaveOutcome.Failed(failureOf(r.error))
        }
    }

    override suspend fun page(chatId: ChatId, fromSequence: Long, limit: Int): List<SavedMessage>? =
        when (val r = store.messages(chatId, fromSequence, limit)) {
            is Outcome.Error -> null

            is Outcome.Ok -> r.value.map {
                SavedMessage(it.sequence, it.dateTime, it.senderAlias, it.kind, it.maskedText)
            }
        }

    override suspend fun memberNames(chatId: ChatId): Map<Alias, String> =
        (store.memberNames(chatId) as? Outcome.Ok)?.value.orEmpty()

    override suspend fun search(chatId: ChatId, text: String): List<SavedMessage>? =
        when (val r = store.search(chatId, text)) {
            is Outcome.Error -> null

            is Outcome.Ok -> r.value.map {
                SavedMessage(it.sequence, it.dateTime, it.senderAlias, it.kind, it.maskedText)
            }
        }

    /**
     * Reads the whole chat a page at a time and computes its statistics off the
     * main thread. The opt-in states that these stored messages were a
     * VerifiedConversation when saved; a chat that needs re-checking is refused.
     */
    @OptIn(VerifiedWhenSaved::class)
    override suspend fun statistics(chatId: ChatId, needsCheck: Boolean): StatsResult {
        if (needsCheck) return StatsResult.NeedsCheck
        val all = ArrayList<AnalysisMessage>()
        var from = 0L
        while (true) {
            val page = when (val r = store.messages(chatId, from, ConversationStore.MAX_PAGE)) {
                is Outcome.Error -> return StatsResult.Failed
                is Outcome.Ok -> r.value
            }
            page.mapTo(all) { AnalysisMessage(it.sequence, it.dateTime, it.senderAlias, it.kind, it.maskedText) }
            if (page.size < ConversationStore.MAX_PAGE) break
            from = page.last().sequence + 1
        }
        val input = AnalysisInput.ofSaved(all, needsReverification = false) ?: return StatsResult.NeedsCheck
        return StatsResult.Ready(withContext(Dispatchers.Default) { ChatStats.of(input) })
    }

    override suspend fun delete(chatId: ChatId): Boolean = (store.delete(chatId) as? Outcome.Ok)?.value == true

    override suspend fun deleteAll(): Boolean = storage.deleteAll() is ResetResult.Completed

    private companion object {
        fun titleOf(names: Map<Alias, String>, masked: String): String {
            if (names.isEmpty()) return masked
            val sorted = names.entries.sortedBy { it.key.number }.map { it.value }
            val shown = sorted.take(3).joinToString(", ")
            return if (sorted.size > 3) "$shown +${sorted.size - 3}" else shown
        }

        fun planOf(p: SavePreview): SavePlan = when (p) {
            is SavePreview.NewChat -> SavePlan.New(p.messages)
            is SavePreview.Append -> SavePlan.Append(p.newMessages, p.matched)
            is SavePreview.NothingNew -> SavePlan.NothingNew(p.matched)
            SavePreview.AlreadyImported -> SavePlan.AlreadySaved
            is SavePreview.NeedsChoice -> SavePlan.NeedsChoice
        }

        fun failureOf(e: StoreError): SaveFailure = when (e) {
            StoreError.NOT_FOUND -> SaveFailure.NOT_FOUND
            StoreError.CHANGED_SINCE_PREPARE, StoreError.WRONG_TICKET -> SaveFailure.CHANGED
            StoreError.STORAGE_FULL -> SaveFailure.FULL
            StoreError.NOT_OPEN, StoreError.CONSTRAINT_FAILED, StoreError.IO_ERROR -> SaveFailure.FAILED
        }

        fun problemOf(p: StorageProblem): ShelfProblem = when (p) {
            StorageProblem.ENVELOPE_MISSING, StorageProblem.WRAPPING_KEY_MISSING,
            StorageProblem.WRAPPING_KEY_INVALIDATED, StorageProblem.KEY_AUTHENTICATION_FAILED -> ShelfProblem.KEY_LOST

            StorageProblem.INSECURE_KEY_STORAGE -> ShelfProblem.INSECURE_DEVICE

            StorageProblem.RESET_INCOMPLETE -> ShelfProblem.RESET_INCOMPLETE

            StorageProblem.UNSUPPORTED_SCHEMA -> ShelfProblem.NEWER_VERSION

            else -> if (p.retryMayHelp) ShelfProblem.TEMPORARY else ShelfProblem.DAMAGED
        }
    }
}
