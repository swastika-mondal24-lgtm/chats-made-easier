package io.github.swastikamondal24.chatsmadeeasier.importing

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportOptions
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.VerifiedConversation
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.ChatId
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import java.time.Instant
import java.time.LocalDateTime
import kotlinx.coroutines.flow.Flow

/*
 * Saved chats as the screens see them (step 9b). The real implementation,
 * StoreShelf, wraps :core:storage (SavedChatStorage + ConversationStore);
 * the view model only knows this interface, so its whole save flow is tested
 * on the JVM with a fake (Python analogy: an abstract base class the tests
 * replace with a stub; C++: a pure virtual interface).
 */

/** Where an import goes. Chosen BEFORE the import runs, so a saved chat keeps its tags (ADR 0013, step 8b). */
sealed interface Destination {
    /** Read and check only; nothing is written to storage. */
    data object JustLook : Destination

    data object NewChat : Destination

    /** Add to a saved chat the person picked. Never guessed from titles or people. */
    data class Existing(val chatId: ChatId) : Destination

    val saves: Boolean get() = this != JustLook
}

/** One saved chat in the list. [title] uses member names when they were saved, else tags. */
data class SavedChatSummary(
    val chatId: ChatId,
    val title: String,
    val updatedAt: Instant,
    val messages: Int,
    val people: Int,
    /** Saved under an older privacy check; check again before analysis (later step). */
    val needsCheck: Boolean,
    /** The person's own name for the chat (step 13c); [title] already shows it. */
    val customName: String? = null
)

/**
 * What a save stores besides the messages, all for the screen only and all
 * encrypted with the chat: members' names (ADR 0015), names of people
 * mentioned and links (ADR 0021), and the person's own name for the chat.
 */
data class SaveExtras(
    val memberNames: Map<Alias, String> = emptyMap(),
    val shownValues: Map<Alias, String> = emptyMap(),
    val chatName: String? = null
) {
    override fun toString(): String =
        "SaveExtras(names=${memberNames.size}, values=${shownValues.size}, named=${chatName != null})"
}

/** At most this many characters in a chat's own name; the store enforces the same. */
const val MAX_CHAT_NAME_CHARS = 80

/** A saved chat's title when the person gave it no name: up to three members' names, else [fallback]. */
fun defaultChatTitle(names: Map<Alias, String>, fallback: String): String {
    if (names.isEmpty()) return fallback
    val sorted = names.entries.sortedBy { it.key.number }.map { it.value }
    val shown = sorted.take(3).joinToString(", ")
    return if (sorted.size > 3) "$shown +${sorted.size - 3}" else shown
}

/** Why saved chats cannot be opened. Plain categories; the screen explains each. */
enum class ShelfProblem {
    /** The key is gone or invalidated (for example after a phone reset or new lock screen). Data cannot be read. */
    KEY_LOST,

    /** The phone cannot keep the key in secure hardware, so the app refuses to save. */
    INSECURE_DEVICE,

    /** Saved by a newer version of the app. */
    NEWER_VERSION,

    /** The files are damaged. */
    DAMAGED,

    /** An earlier "delete all" did not finish. */
    RESET_INCOMPLETE,

    /** May work if tried again (for example the key store was busy). */
    TEMPORARY
}

sealed interface ShelfOpen {
    data object Ready : ShelfOpen

    /** Nothing saved yet; storage is created on the first save. */
    data object NotCreated : ShelfOpen

    data class Problem(val problem: ShelfProblem) : ShelfOpen
}

/** A destination prepared for one import: the import must run with [optionsFor]. */
interface PreparedSave {
    val destination: Destination

    fun optionsFor(base: ImportOptions): ImportOptions
}

/** What saving would do. Shown before anything is written. */
sealed interface SavePlan {
    data class New(val messages: Int) : SavePlan

    data class Append(val newMessages: Int, val alreadySaved: Int) : SavePlan

    data class NothingNew(val alreadySaved: Int) : SavePlan

    data object AlreadySaved : SavePlan

    /** The export does not line up with the saved chat: replace it, or save separately. */
    data object NeedsChoice : SavePlan
}

enum class SaveFailure {
    /** The saved chat was deleted meanwhile. */
    NOT_FOUND,

    /** The saved chat changed since the import started; import again. */
    CHANGED,

    /** The phone is full. Nothing was written. */
    FULL,

    /** Storage is closed or failed. Nothing was written. */
    FAILED
}

sealed interface PrepareResult {
    data class Ready(val prepared: PreparedSave) : PrepareResult

    data class Failed(val failure: SaveFailure) : PrepareResult

    data class Unavailable(val problem: ShelfProblem) : PrepareResult
}

sealed interface PlanResult {
    data class Ok(val plan: SavePlan) : PlanResult

    data class Failed(val failure: SaveFailure) : PlanResult
}

sealed interface SaveOutcome {
    data class Saved(val chatId: ChatId, val added: Int, val alreadySaved: Int, val replaced: Boolean) : SaveOutcome

    data class NotSaved(val plan: SavePlan) : SaveOutcome

    data class Failed(val failure: SaveFailure) : SaveOutcome
}

/** One stored message (masked text only). */
data class SavedMessage(
    val sequence: Long,
    val dateTime: LocalDateTime,
    val senderAlias: Alias?,
    val kind: MessageKind,
    val maskedText: String
) {
    override fun toString(): String = "SavedMessage($sequence, $kind, <${maskedText.length} chars>)"
}

/** Saved-chat storage, as the view model uses it. Every call is safe from the main thread. */
interface ChatShelf {
    /** False when this build has no storage (UI tests); the app then imports for viewing only. */
    val available: Boolean

    suspend fun open(create: Boolean): ShelfOpen

    /** The saved chats, newest first, updated live. Null if storage is not open. */
    suspend fun chats(): Flow<List<SavedChatSummary>>?

    suspend fun prepare(destination: Destination): PrepareResult

    suspend fun preview(prepared: PreparedSave, conversation: VerifiedConversation): PlanResult

    suspend fun save(
        prepared: PreparedSave,
        conversation: VerifiedConversation,
        replace: Boolean,
        extras: SaveExtras
    ): SaveOutcome

    suspend fun page(chatId: ChatId, fromSequence: Long, limit: Int): List<SavedMessage>?

    suspend fun memberNames(chatId: ChatId): Map<Alias, String>

    /** Step 13c: names of people mentioned and links of a saved chat (ADR 0021). Members' names are separate. */
    suspend fun shownValues(chatId: ChatId): Map<Alias, String> = emptyMap()

    /** Step 13c: the person's own name for a saved chat; blank goes back to the default. True when stored. */
    suspend fun rename(chatId: ChatId, name: String): Boolean = false

    /**
     * Step 11: every masked message of a saved chat, in chat order, read a page
     * at a time (about 10 MB at 50,000 messages). Null if storage failed.
     */
    suspend fun allMessages(chatId: ChatId): List<AnalysisMessage>?

    suspend fun delete(chatId: ChatId): Boolean

    /** Deletes every saved chat and the key. True when nothing is left. */
    suspend fun deleteAll(): Boolean

    companion object {
        /** No storage: viewing only. Used by tests and previews. */
        val NONE: ChatShelf = object : ChatShelf {
            override val available = false

            override suspend fun open(create: Boolean) = ShelfOpen.NotCreated

            override suspend fun chats(): Flow<List<SavedChatSummary>>? = null

            override suspend fun prepare(destination: Destination) = PrepareResult.Failed(SaveFailure.FAILED)

            override suspend fun preview(prepared: PreparedSave, conversation: VerifiedConversation) =
                PlanResult.Failed(SaveFailure.FAILED)

            override suspend fun save(
                prepared: PreparedSave,
                conversation: VerifiedConversation,
                replace: Boolean,
                extras: SaveExtras
            ) = SaveOutcome.Failed(SaveFailure.FAILED)

            override suspend fun page(chatId: ChatId, fromSequence: Long, limit: Int): List<SavedMessage>? = null

            override suspend fun memberNames(chatId: ChatId): Map<Alias, String> = emptyMap()

            override suspend fun allMessages(chatId: ChatId): List<AnalysisMessage>? = null

            override suspend fun delete(chatId: ChatId) = false

            override suspend fun deleteAll() = false
        }
    }
}
