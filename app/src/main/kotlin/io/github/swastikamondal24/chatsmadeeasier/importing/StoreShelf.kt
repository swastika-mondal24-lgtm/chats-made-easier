package io.github.swastikamondal24.chatsmadeeasier.importing

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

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
                            c.customName ?: defaultChatTitle(names, c.maskedTitle),
                            c.updatedAt,
                            c.messageCount,
                            c.participantCount,
                            c.needsReverification,
                            c.customName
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
        extras: SaveExtras
    ): SaveOutcome {
        val ticket = (prepared as? Prepared)?.ticket ?: return SaveOutcome.Failed(SaveFailure.FAILED)
        val r = store.save(ticket, conversation, replace, extras.memberNames, extras.shownValues, extras.chatName)
        return when (r) {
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

    override suspend fun shownValues(chatId: ChatId): Map<Alias, String> =
        (store.shownValues(chatId) as? Outcome.Ok)?.value.orEmpty()

    override suspend fun rename(chatId: ChatId, name: String): Boolean =
        (store.rename(chatId, name) as? Outcome.Ok)?.value == true

    /** Reads the whole chat a page at a time (for statistics and search, step 11). */
    override suspend fun allMessages(chatId: ChatId): List<AnalysisMessage>? {
        val all = ArrayList<AnalysisMessage>()
        var from = 0L
        while (true) {
            // The store caps each page itself; stop at the first empty page, so
            // this does not depend on that cap (one extra, empty query).
            val page = when (val r = store.messages(chatId, from)) {
                is Outcome.Error -> return null
                is Outcome.Ok -> r.value
            }
            if (page.isEmpty()) break
            page.mapTo(all) { AnalysisMessage(it.sequence, it.dateTime, it.senderAlias, it.kind, it.maskedText) }
            from = page.last().sequence + 1
        }
        return all
    }

    override suspend fun delete(chatId: ChatId): Boolean = (store.delete(chatId) as? Outcome.Ok)?.value == true

    override suspend fun deleteAll(): Boolean = storage.deleteAll() is ResetResult.Completed

    private companion object {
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
