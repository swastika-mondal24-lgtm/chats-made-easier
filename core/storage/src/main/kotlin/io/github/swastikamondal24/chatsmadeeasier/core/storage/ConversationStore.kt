package io.github.swastikamondal24.chatsmadeeasier.core.storage

import android.database.SQLException
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteFullException
import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.AliasContinuation
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportOptions
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportPipeline
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.VerifiedConversation
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.ChatId
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageId
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import io.github.swastikamondal24.chatsmadeeasier.core.model.TimestampPrecision
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalDateTime
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Where an import will be saved. Chosen by the person BEFORE the import runs, so aliases can continue. */
sealed interface SaveTarget {
    /** A new saved chat. */
    data object NewChat : SaveTarget

    /** Add to (or replace) a saved chat the person picked. Never guessed from a title or participants. */
    data class Existing(val chatId: ChatId) : SaveTarget
}

/**
 * Binds one import to one save: the target chat, the chat's digest secret,
 * the revision seen when preparing, and a batch id that makes a retried save
 * harmless. Get it from [ConversationStore.prepare], run the import with
 * [importOptions], then pass it to [ConversationStore.preview] and
 * [ConversationStore.save]. Holds a secret: never log it (toString is redacted).
 */
class SaveTicket internal constructor(
    internal val target: SaveTarget,
    internal val chatId: ChatId,
    secret: ByteArray,
    internal val expectedRevision: Long,
    known: Map<String, Alias>
) {
    private val secretBytes = secret.copyOf()
    internal val secret: ByteArray get() = secretBytes.copyOf()
    internal val batchId: String = UUID.randomUUID().toString()
    internal val continuation = AliasContinuation(secretBytes, known)

    /** Import options to use for this save: [base] plus the alias continuation of the target chat. */
    fun importOptions(base: ImportOptions = ImportOptions()): ImportOptions = base.copy(continuation = continuation)

    override fun toString(): String = "SaveTicket(target=$target)"
}

/** What saving would do, shown to the person before anything is written. */
sealed interface SavePreview {
    data class NewChat(val messages: Int) : SavePreview

    /** [newMessages] would be added after the stored ones; [matched] lined up. */
    data class Append(val newMessages: Int, val matched: Int) : SavePreview

    /** Everything in this export is already saved. */
    data class NothingNew(val matched: Int) : SavePreview

    /** This exact file was saved before. */
    data object AlreadyImported : SavePreview

    /** No reliable match: ask the person to replace the saved chat or save this as a separate chat. */
    data class NeedsChoice(val reason: String) : SavePreview
}

sealed interface SaveResult {
    data class Saved(val chatId: ChatId, val added: Int, val matched: Int, val replaced: Boolean) : SaveResult

    /** Nothing written; [preview] says why (already imported, nothing new, or a choice is needed). */
    data class NotSaved(val preview: SavePreview) : SaveResult

    data class Failed(val error: StoreError) : SaveResult
}

enum class StoreError {
    /** Storage is not open; call SavedChatStorage.open first. */
    NOT_OPEN,

    /** The target chat does not exist (deleted since the ticket was made). */
    NOT_FOUND,

    /** The chat changed since [ConversationStore.prepare]; prepare and import again. */
    CHANGED_SINCE_PREPARE,

    /** The conversation was not imported with this ticket's options (aliases would not match). */
    WRONG_TICKET,

    /** The phone is out of space. Nothing was written. */
    STORAGE_FULL,

    /** A database rule was violated (a bug); nothing was written. */
    CONSTRAINT_FAILED,

    /** Another database or disk error; nothing was written. */
    IO_ERROR
}

/** One saved chat in the list. [maskedTitle] has no real names; [customName] is the person's own words. */
data class SavedConversation(
    val chatId: ChatId,
    val maskedTitle: String,
    val updatedAt: Instant,
    val messageCount: Int,
    val participantCount: Int,
    /** True if parser, masking or scanner changed since it was verified; check again before analysis. */
    val needsReverification: Boolean,
    /** The name the person gave the chat (step 13c), or null. Screen only. */
    val customName: String? = null
) {
    override fun toString(): String = "SavedConversation($chatId, messages=$messageCount, named=${customName != null})"
}

/** One stored message, as read back. Masked text only. */
data class StoredMessage(
    val id: MessageId,
    val sequence: Long,
    val dateTime: LocalDateTime,
    val precision: TimestampPrecision,
    val senderAlias: Alias?,
    val kind: MessageKind,
    val maskedText: String
) {
    override fun toString(): String = "StoredMessage(sequence=$sequence, kind=$kind, text=<${maskedText.length} chars>)"
}

/**
 * The only way to put chats into storage or read them back (Phase 1, step 8b).
 *
 * - [save] accepts only a [VerifiedConversation] (which only the import
 *   module can build, from messages that passed masking and the residual
 *   scan). Review-required messages, raw text and names cannot reach it.
 * - Every save is one database transaction: conversation, participants,
 *   alias digests, messages, finding counts and the new revision are
 *   published together or not at all. Cancelling before commit leaves nothing.
 * - A retried save (same ticket) or the same file saved twice changes nothing.
 * - Re-imports are matched by aligned digests ([OverlapMatcher]); repeated
 *   identical messages are kept; an unclear match asks the person.
 * - All work is serialised by [SavedChatStorage]'s lock, so two saves to the
 *   same chat cannot interleave.
 */
class ConversationStore(private val storage: SavedChatStorage) {
    private val random = SecureRandom()

    /** Step 1: choose the target, get the options for the import. */
    suspend fun prepare(target: SaveTarget): Outcome<SaveTicket> = guarded { db ->
        when (target) {
            SaveTarget.NewChat -> {
                val secret = ByteArray(KeyedDigests.SECRET_BYTES).also { random.nextBytes(it) }
                Outcome.Ok(SaveTicket(target, ChatId.random(), secret, 0L, emptyMap()))
            }

            is SaveTarget.Existing -> {
                val dao = db.conversationDao()
                val id = target.chatId.value
                val revision = dao.revision(id) ?: return@guarded Outcome.Error(StoreError.NOT_FOUND)
                val secret = dao.digestSecret(id) ?: return@guarded Outcome.Error(StoreError.NOT_FOUND)
                val known = dao.aliasKeys(id).associate { KeyedDigests.hex(it.digest) to Alias(it.alias) }
                Outcome.Ok(SaveTicket(target, target.chatId, secret, revision, known))
            }
        }
    }

    /** Step 2: what would [save] do? Writes nothing. */
    suspend fun preview(ticket: SaveTicket, conversation: VerifiedConversation): Outcome<SavePreview> = guarded { db ->
        when (val p = plan(db, ticket, conversation)) {
            is Planned.Error -> Outcome.Error(p.error)
            is Planned.Ready -> Outcome.Ok(p.preview)
        }
    }

    /**
     * Step 3: save. For a saved chat, new messages are appended when the match is
     * clear. If the person was asked ([SavePreview.NeedsChoice]) and chose to
     * replace, pass [replace] = true: the saved chat's messages are swapped for
     * this export's in the same transaction. To keep the export separately
     * instead, prepare a [SaveTarget.NewChat] ticket and import again.
     *
     * [memberNames]: display names of the chat's members, by sender alias, for
     * the screen (step 9b, ADR 0015). Only aliases that send messages in
     * [conversation] are kept; anything else is dropped. A stored name is
     * never overwritten by a later import.
     *
     * [shownValues] (step 13c, ADR 0021): names of people mentioned and links,
     * by alias, for the screen. Only PERSON and URL aliases that appear in
     * [conversation] are kept; every other family (phone, email, ID, secret)
     * is dropped here, whatever the caller passes.
     *
     * [chatName]: the person's own name for the chat, or null for the default title.
     */
    suspend fun save(
        ticket: SaveTicket,
        conversation: VerifiedConversation,
        replace: Boolean = false,
        memberNames: Map<Alias, String> = emptyMap(),
        shownValues: Map<Alias, String> = emptyMap(),
        chatName: String? = null
    ): SaveResult {
        val extras = Extras(
            names = cleanNames(conversation, memberNames),
            values = cleanValues(conversation, shownValues),
            chatName = cleanChatName(chatName)
        )
        val result = guarded { db -> Outcome.Ok(saveLocked(db, ticket, conversation, replace, extras)) }
        return when (result) {
            is Outcome.Ok -> result.value
            is Outcome.Error -> SaveResult.Failed(result.error)
        }
    }

    /** Deletes one saved chat and everything derived from it. Best effort, not cryptographic erasure (ADR 0013). */
    suspend fun delete(chatId: ChatId): Outcome<Boolean> = guarded { db ->
        val deleted = db.withWriteTransaction { db.conversationDao().deleteConversation(chatId.value) } > 0
        // Move the deleted pages out of the write-ahead log into the (secure-deleted) main file.
        db.useWriterConnection { connection ->
            connection.usePrepared("PRAGMA wal_checkpoint(TRUNCATE)") { statement ->
                while (statement.step()) Unit
            }
        }
        Outcome.Ok(deleted)
    }

    /** Display names of a saved chat's members, by alias (screen only; ADR 0015). Empty if none were saved. */
    suspend fun memberNames(chatId: ChatId): Outcome<Map<Alias, String>> = guarded { db ->
        Outcome.Ok(db.conversationDao().participantNames(chatId.value).associate { Alias(it.alias) to it.displayName })
    }

    /**
     * Names of people mentioned and links of a saved chat, by alias (screen
     * only; ADR 0021). Members' names come from [memberNames]. Empty for chats
     * saved before step 13c until another export is added.
     */
    suspend fun shownValues(chatId: ChatId): Outcome<Map<Alias, String>> = guarded { db ->
        Outcome.Ok(
            db.conversationDao().shownValues(chatId.value)
                .filter { Alias.PATTERN.matches(it.alias) }
                .associate { Alias(it.alias) to it.value }
        )
    }

    /**
     * Gives a saved chat the person's own name; blank or null goes back to the
     * default title. False when the chat does not exist. Not a new revision:
     * a rename never makes a save that is being prepared fail.
     */
    suspend fun rename(chatId: ChatId, name: String?): Outcome<Boolean> = guarded { db ->
        val clean = cleanChatName(name)
        Outcome.Ok(db.withWriteTransaction { db.conversationDao().setCustomName(chatId.value, clean) } > 0)
    }

    /** The saved chats, newest first, updated live. Collect only while storage is open. */
    suspend fun conversations(): Outcome<Flow<List<SavedConversation>>> = guarded { db ->
        val current = ImportPipeline.CURRENT_VERSIONS
        Outcome.Ok(
            db.conversationDao().observeSummaries().map { rows ->
                rows.map { r ->
                    SavedConversation(
                        ChatId(r.id),
                        r.maskedTitle,
                        Instant.ofEpochMilli(r.updatedAt),
                        r.messageCount,
                        r.participantCount,
                        needsReverification = r.parserVersion < current.parser || r.engineVersion < current.engine ||
                            r.scannerVersion < current.scanner,
                        customName = r.customName
                    )
                }
            }
        )
    }

    /** One page of a chat (at most [MAX_PAGE] messages), from [fromSequence]. */
    suspend fun messages(chatId: ChatId, fromSequence: Long = 0, limit: Int = MAX_PAGE): Outcome<List<StoredMessage>> =
        guarded { db ->
            val rows = db.conversationDao().page(chatId.value, fromSequence, limit.coerceIn(1, MAX_PAGE))
            Outcome.Ok(
                rows.map {
                    StoredMessage(
                        MessageId(it.id),
                        it.sequence,
                        LocalDateTime.parse(it.localTime),
                        TimestampPrecision.valueOf(it.precision),
                        it.senderAlias?.let(::Alias),
                        MessageKind.valueOf(it.kind),
                        it.maskedText
                    )
                }
            )
        }

    // ---------------------------------------------------------------------

    private sealed interface Planned {
        data class Ready(
            val preview: SavePreview,
            val digests: List<ByteArray>,
            val sourceDigest: ByteArray,
            val storedCount: Int,
            val firstNew: Int
        ) : Planned

        data class Error(val error: StoreError) : Planned
    }

    private suspend fun plan(db: ChatDatabase, ticket: SaveTicket, conversation: VerifiedConversation): Planned {
        if (!importedWith(ticket, conversation)) return Planned.Error(StoreError.WRONG_TICKET)
        val digests = KeyedDigests(ticket.secret)
        val messageDigests = conversation.messages.map {
            digests.message(
                it.dateTime.toString(),
                it.precision.name,
                it.kind.name,
                it.senderAlias?.value,
                it.maskedText
            )
        }
        val source = digests.source(conversation.transcriptSha256)
        if (ticket.target is SaveTarget.NewChat) {
            return Planned.Ready(SavePreview.NewChat(conversation.messages.size), messageDigests, source, 0, 0)
        }
        val dao = db.conversationDao()
        val id = ticket.chatId.value
        val revision = dao.revision(id) ?: return Planned.Error(StoreError.NOT_FOUND)
        if (revision != ticket.expectedRevision) return Planned.Error(StoreError.CHANGED_SINCE_PREPARE)
        if (dao.sourceCount(id, source) >
            0
        ) {
            return Planned.Ready(SavePreview.AlreadyImported, messageDigests, source, 0, 0)
        }
        val stored = dao.contentDigests(id)
        val preview = when (val p = OverlapMatcher.plan(stored, messageDigests)) {
            is OverlapMatcher.Plan.Append ->
                if (p.firstNew >= messageDigests.size) {
                    SavePreview.NothingNew(p.matched)
                } else {
                    SavePreview.Append(messageDigests.size - p.firstNew, p.matched)
                }

            is OverlapMatcher.Plan.NothingNew -> SavePreview.NothingNew(p.matched)

            is OverlapMatcher.Plan.Uncertain -> SavePreview.NeedsChoice(p.reason.name)
        }
        val firstNew = (preview as? SavePreview.Append)?.let { messageDigests.size - it.newMessages } ?: 0
        return Planned.Ready(preview, messageDigests, source, stored.size, firstNew)
    }

    /**
     * Was [conversation] imported with this ticket's options? Otherwise its
     * aliases were numbered without the saved chat's history (or for another
     * chat) and would not line up with the stored ones.
     */
    private fun importedWith(ticket: SaveTicket, conversation: VerifiedConversation): Boolean =
        conversation.wasImportedWith(ticket.continuation)

    private suspend fun saveLocked(
        db: ChatDatabase,
        ticket: SaveTicket,
        conversation: VerifiedConversation,
        replace: Boolean,
        extras: Extras
    ): SaveResult {
        val names = extras.names
        val dao = db.conversationDao()
        if (dao.batchCount(ticket.batchId) > 0) return SaveResult.NotSaved(SavePreview.AlreadyImported)
        val planned = when (val p = plan(db, ticket, conversation)) {
            is Planned.Error -> return SaveResult.Failed(p.error)
            is Planned.Ready -> p
        }
        val mode = when (planned.preview) {
            is SavePreview.NewChat -> Mode.NEW
            is SavePreview.Append -> Mode.APPEND
            is SavePreview.NeedsChoice -> if (replace) Mode.REPLACE else return SaveResult.NotSaved(planned.preview)
            SavePreview.AlreadyImported, is SavePreview.NothingNew -> return SaveResult.NotSaved(planned.preview)
        }
        val id = ticket.chatId.value
        val now = System.currentTimeMillis()
        val versions = conversation.versions
        val incoming = conversation.messages
        val from = if (mode == Mode.APPEND) planned.firstNew else 0
        val baseSequence = if (mode == Mode.APPEND) planned.storedCount.toLong() else 0L

        db.withWriteTransaction {
            val existingParticipants = if (mode == Mode.APPEND) dao.participants(id) else emptyList()
            when (mode) {
                Mode.NEW -> dao.insertConversation(
                    ConversationEntity(
                        id = id, maskedTitle = titleFor(incoming.mapNotNull { it.senderAlias }.distinct()),
                        createdAt = now, updatedAt = now, revision = 0, storageMode = "SAVED",
                        messageCount = 0, participantCount = 0, parserVersion = versions.parser,
                        engineVersion = versions.engine, scannerVersion = versions.scanner,
                        verificationStatus = "VERIFIED", digestSecret = ticket.secret,
                        customName = extras.chatName
                    )
                )

                Mode.REPLACE -> {
                    // Old batches go too, so the replaced file can be imported again later.
                    dao.deleteBatches(id)
                    dao.deleteMessages(id)
                    dao.deleteParticipants(id)
                    dao.deleteFindingCounts(id)
                    // Values of messages that are gone go with them; the new export brings its own.
                    dao.deleteShownValues(id)
                }

                Mode.APPEND -> Unit
            }
            if (mode != Mode.NEW && extras.chatName != null) dao.setCustomName(id, extras.chatName)

            // Participants: everyone who sends in the stored part, in order of first appearance.
            val known = existingParticipants.map { it.alias }.toMutableSet()
            var ordinal = existingParticipants.size
            val newParticipants = ArrayList<ParticipantEntity>()
            for (alias in incoming.subList(from, incoming.size).mapNotNull { it.senderAlias?.value }.distinct()) {
                if (known.add(alias)) newParticipants += ParticipantEntity(id, alias, ordinal++, names[alias])
            }
            dao.insertParticipants(newParticipants)
            // Members saved before 9b (no name yet) get one now; stored names are kept.
            for (p in existingParticipants) {
                names[p.alias]?.let { dao.setDisplayNameIfMissing(id, p.alias, it) }
            }

            // Names of people mentioned and links. Aliases are stable across imports of one chat
            // (alias_keys), so a value already stored for an alias is the same value: keep it.
            dao.insertShownValuesIfNew(
                extras.values.map { (alias, value) -> ShownValueEntity(id, alias.value, kindOf(alias), value) }
            )

            dao.insertAliasKeysIfNew(
                conversation.aliasDigests.map {
                    AliasKeyEntity(
                        id,
                        KeyedDigests.unhex(it.digestHex),
                        it.alias.value,
                        it.entityType,
                        it.canonicalVersion
                    )
                }
            )
            dao.insertBatch(
                ImportBatchEntity(
                    ticket.batchId,
                    id,
                    planned.sourceDigest,
                    now,
                    versions.parser,
                    mode.name,
                    messagesAdded = incoming.size - from,
                    messagesMatched = from
                )
            )
            // Bounded chunks keep the statement batches small inside the one transaction.
            for (start in from until incoming.size step CHUNK) {
                val end = minOf(start + CHUNK, incoming.size)
                dao.insertMessages(
                    (start until end).map { i ->
                        val m = incoming[i]
                        MessageEntity(
                            id = m.id.value, chatId = id, sequence = baseSequence + (i - from),
                            localTime = m.dateTime.toString(), precision = m.precision.name,
                            senderAlias = m.senderAlias?.value, kind = m.kind.name, maskedText = m.maskedText,
                            parseStatus = m.parseStatus.name, parserVersion = m.parserVersion,
                            batchId = ticket.batchId, contentDigest = planned.digests[i]
                        )
                    }
                )
            }
            dao.insertFindingCounts(
                conversation.findingCounts.map {
                    ScanFindingCountEntity(id, ticket.batchId, it.category, it.severity, it.count, versions.scanner)
                }
            )
            val total = baseSequence.toInt() + (incoming.size - from)
            val expected = if (mode == Mode.NEW) 0L else ticket.expectedRevision
            val published = dao.publishRevision(
                id,
                expected,
                now,
                total,
                known.size,
                versions.parser,
                versions.engine,
                versions.scanner
            )
            if (published != 1) throw ChangedSincePrepare()
        }
        return SaveResult.Saved(ticket.chatId, incoming.size - from, from, mode == Mode.REPLACE)
    }

    private enum class Mode { NEW, APPEND, REPLACE }

    /** What a save stores besides messages: names, values and the chat's own name, already cleaned. */
    private class Extras(val names: Map<String, String>, val values: Map<Alias, String>, val chatName: String?)

    /**
     * Keeps only names of people (PERSON) and links (URL) whose tag appears in
     * [conversation]'s messages, minus members (their names are in participants).
     * Trims and bounds them; a link too long to keep whole is dropped, not cut.
     */
    private fun cleanValues(conversation: VerifiedConversation, values: Map<Alias, String>): Map<Alias, String> {
        if (values.isEmpty()) return emptyMap()
        val senders = conversation.messages.mapNotNullTo(HashSet()) { it.senderAlias }
        val present = HashSet<String>()
        for (m in conversation.messages) TAG.findAll(m.maskedText).forEach { present += it.value }
        val out = LinkedHashMap<Alias, String>()
        for ((alias, raw) in values) {
            if (alias in senders || alias.value !in present) continue
            val value = raw.trim()
            if (value.isEmpty()) continue
            when (alias.category) {
                PERSON -> out[alias] = bounded(value, MAX_NAME_CHARS)
                URL -> if (value.length <= MAX_LINK_CHARS) out[alias] = value
            }
        }
        return out
    }

    private fun kindOf(alias: Alias): String = if (alias.category == URL) "LINK" else "NAME"

    /** Keeps names only for aliases that send messages in [conversation]; trims and bounds them. */
    private fun cleanNames(conversation: VerifiedConversation, names: Map<Alias, String>): Map<String, String> {
        if (names.isEmpty()) return emptyMap()
        val senders = conversation.messages.mapNotNullTo(HashSet()) { it.senderAlias }
        return names.entries
            .filter { (alias, name) -> alias in senders && name.isNotBlank() }
            .associate { (alias, name) -> alias.value to bounded(name.trim(), MAX_NAME_CHARS) }
    }

    /** Thrown inside the transaction to roll it back. */
    private class ChangedSincePrepare : Exception(null, null, false, false)

    /** A result or a [StoreError]; database exceptions never escape (their messages can quote SQL). */
    sealed interface Outcome<out T> {
        data class Ok<T>(val value: T) : Outcome<T>

        data class Error(val error: StoreError) : Outcome<Nothing>
    }

    private suspend fun <T> guarded(block: suspend (ChatDatabase) -> Outcome<T>): Outcome<T> = try {
        storage.withDatabase { block(it) } ?: Outcome.Error(StoreError.NOT_OPEN)
    } catch (_: ChangedSincePrepare) {
        Outcome.Error(StoreError.CHANGED_SINCE_PREPARE)
    } catch (_: SQLiteFullException) {
        Outcome.Error(StoreError.STORAGE_FULL)
    } catch (_: SQLiteConstraintException) {
        Outcome.Error(StoreError.CONSTRAINT_FAILED)
    } catch (_: SQLException) {
        Outcome.Error(StoreError.IO_ERROR)
    }

    private companion object {
        const val MAX_PAGE = 500
        const val MAX_NAME_CHARS = 200
        const val MAX_LINK_CHARS = 2_048
        const val MAX_CHAT_NAME_CHARS = 80
        const val CHUNK = 1_000
        const val PERSON = "PERSON"
        const val URL = "URL"
        val TAG = Regex("\\b[A-Z]+_[1-9][0-9]{0,5}\\b")
        private val SPACES = Regex("\\s+")

        /** The person's name for a chat on one line, at most [MAX_CHAT_NAME_CHARS]; blank means none. */
        fun cleanChatName(name: String?): String? =
            name?.let { bounded(SPACES.replace(it, " ").trim(), MAX_CHAT_NAME_CHARS) }?.ifBlank { null }

        /** At most [max] characters, never ending in half of an emoji (a UTF-16 surrogate pair). */
        fun bounded(text: String, max: Int): String {
            if (text.length <= max) return text
            val cut = if (Character.isHighSurrogate(text[max - 1])) max - 1 else max
            return text.substring(0, cut).trimEnd()
        }

        /** "Chat with PERSON_1, PERSON_2 and 3 others": built from aliases only. */
        fun titleFor(senders: List<Alias>): String {
            val shown = senders.take(3).joinToString(", ") { it.value }
            val more = senders.size - 3
            return when {
                senders.isEmpty() -> "Saved chat"
                more > 0 -> "Chat with $shown and $more others"
                else -> "Chat with $shown"
            }
        }
    }
}
