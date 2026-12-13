package io.github.swastikamondal24.chatsmadeeasier.core.storage

import androidx.room3.AutoMigration
import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.RoomDatabase
import kotlinx.coroutines.flow.Flow

/**
 * The Room database. `abstract`: KSP generates the implementation
 * (`ChatDatabase_Impl`) at build time, with all SQL checked against the
 * entities. Opened only by [EncryptedDatabaseOpener], always through SQLCipher.
 *
 * `exportSchema = true` writes schemas/\u2026/<version>.json, which is committed, so a
 * reviewer sees every change to the table layout and each new version needs a
 * written migration. There is deliberately no destructive fallback: a schema
 * Room cannot migrate is an error, not a reason to wipe the person's data.
 */
@Database(
    entities = [
        StorageMetaEntity::class,
        ConversationEntity::class,
        ParticipantEntity::class,
        ImportBatchEntity::class,
        MessageEntity::class,
        AliasKeyEntity::class,
        ScanFindingCountEntity::class,
        ShownValueEntity::class
    ],
    version = ChatDatabase.SCHEMA_VERSION,
    exportSchema = true,
    // 1 -> 2 (step 9b) only adds the nullable participants.display_name column.
    // 2 -> 3 (step 13c) adds the nullable conversations.custom_name column and
    // the new shown_values table. Room generates both migrations from the
    // committed schema files and checks them at build time; existing rows keep
    // NULL names and no stored values. Nothing is rewritten or deleted.
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)]
)
internal abstract class ChatDatabase : RoomDatabase() {
    abstract fun metaDao(): MetaDao

    abstract fun conversationDao(): ConversationDao

    companion object {
        const val SCHEMA_VERSION = 3
    }
}

/*
 * DAO = "data access object": an interface of queries. Room 3 requires every
 * DAO function to be `suspend` (or return a Flow), so database work can never
 * run on the main thread by accident. A `suspend fun` is Kotlin's version of
 * Python's `async def`: it can pause while waiting for I/O without blocking a thread.
 */

@Dao
internal interface MetaDao {
    @Query("SELECT value FROM storage_meta WHERE `key` = :key")
    suspend fun get(key: String): ByteArray?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(entry: StorageMetaEntity)
}

/**
 * Low-level row access, used by the repository (step 8b) inside its
 * transactions and by the encrypted-storage tests. Not visible outside this module.
 */
@Dao
internal interface ConversationDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertConversation(row: ConversationEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertParticipants(rows: List<ParticipantEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertBatch(row: ImportBatchEntity)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertMessages(rows: List<MessageEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertAliasKeys(rows: List<AliasKeyEntity>)

    /** Re-import: a digest already stored for this chat is kept as it is. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAliasKeysIfNew(rows: List<AliasKeyEntity>)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertFindingCounts(rows: List<ScanFindingCountEntity>)

    /** Names of people mentioned and links (step 13c). A value already stored for an alias is kept. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertShownValuesIfNew(rows: List<ShownValueEntity>)

    @Query("SELECT alias, value FROM shown_values WHERE chat_id = :chatId")
    suspend fun shownValues(chatId: String): List<ShownValueRow>

    @Query("DELETE FROM shown_values WHERE chat_id = :chatId")
    suspend fun deleteShownValues(chatId: String)

    /** The person's own name for a chat; null goes back to the default title. Not a new revision. */
    @Query("UPDATE conversations SET custom_name = :name WHERE id = :chatId")
    suspend fun setCustomName(chatId: String, name: String?): Int

    @Query("SELECT COUNT(*) FROM conversations")
    suspend fun conversationCount(): Int

    @Query("SELECT COUNT(*) FROM messages WHERE chat_id = :chatId")
    suspend fun messageCount(chatId: String): Int

    @Query("SELECT masked_text FROM messages WHERE chat_id = :chatId ORDER BY sequence LIMIT :limit")
    suspend fun maskedTexts(chatId: String, limit: Int): List<String>

    /** Deletes a conversation; foreign keys cascade to every table that belongs to it. */
    @Query("DELETE FROM conversations WHERE id = :chatId")
    suspend fun deleteConversation(chatId: String): Int

    @Query(
        "SELECT (SELECT COUNT(*) FROM participants WHERE chat_id = :chatId) + " +
            "(SELECT COUNT(*) FROM import_batches WHERE chat_id = :chatId) + " +
            "(SELECT COUNT(*) FROM messages WHERE chat_id = :chatId) + " +
            "(SELECT COUNT(*) FROM alias_keys WHERE chat_id = :chatId) + " +
            "(SELECT COUNT(*) FROM scan_findings WHERE chat_id = :chatId) + " +
            "(SELECT COUNT(*) FROM shown_values WHERE chat_id = :chatId)"
    )
    suspend fun rowsBelongingTo(chatId: String): Int

    @Query("SELECT revision FROM conversations WHERE id = :chatId")
    suspend fun revision(chatId: String): Long?

    @Query("SELECT digest_secret FROM conversations WHERE id = :chatId")
    suspend fun digestSecret(chatId: String): ByteArray?

    @Query("SELECT digest, alias FROM alias_keys WHERE chat_id = :chatId")
    suspend fun aliasKeys(chatId: String): List<AliasKeyRow>

    @Query("SELECT alias, ordinal FROM participants WHERE chat_id = :chatId ORDER BY ordinal")
    suspend fun participants(chatId: String): List<ParticipantRow>

    @Query("SELECT alias, display_name FROM participants WHERE chat_id = :chatId AND display_name IS NOT NULL")
    suspend fun participantNames(chatId: String): List<ParticipantNameRow>

    /** Fills in a member's name only where none is stored (chats saved before 9b, or a newcomer). */
    @Query(
        "UPDATE participants SET display_name = :name " +
            "WHERE chat_id = :chatId AND alias = :alias AND display_name IS NULL"
    )
    suspend fun setDisplayNameIfMissing(chatId: String, alias: String, name: String): Int

    /** Every stored message's keyed digest, in chat order, for matching a re-import. */
    @Query("SELECT content_digest FROM messages WHERE chat_id = :chatId ORDER BY sequence")
    suspend fun contentDigests(chatId: String): List<ByteArray>

    @Query("SELECT COUNT(*) FROM import_batches WHERE id = :batchId")
    suspend fun batchCount(batchId: String): Int

    @Query("SELECT COUNT(*) FROM import_batches WHERE chat_id = :chatId")
    suspend fun batchCountForChat(chatId: String): Int

    @Query("SELECT COUNT(*) FROM import_batches WHERE chat_id = :chatId AND source_digest = :sourceDigest")
    suspend fun sourceCount(chatId: String, sourceDigest: ByteArray): Int

    @Query("DELETE FROM import_batches WHERE chat_id = :chatId")
    suspend fun deleteBatches(chatId: String)

    @Query("DELETE FROM messages WHERE chat_id = :chatId")
    suspend fun deleteMessages(chatId: String)

    @Query("DELETE FROM participants WHERE chat_id = :chatId")
    suspend fun deleteParticipants(chatId: String)

    @Query("DELETE FROM scan_findings WHERE chat_id = :chatId")
    suspend fun deleteFindingCounts(chatId: String)

    /**
     * Publishes a new revision, but only if nobody else changed the chat since
     * the save was prepared ([expected]). Returns 0 rows when it was changed.
     */
    @Query(
        "UPDATE conversations SET updated_at = :now, revision = revision + 1, message_count = :messages, " +
            "participant_count = :participants, parser_version = :parser, engine_version = :engine, " +
            "scanner_version = :scanner, verification_status = 'VERIFIED' " +
            "WHERE id = :chatId AND revision = :expected"
    )
    suspend fun publishRevision(
        chatId: String,
        expected: Long,
        now: Long,
        messages: Int,
        participants: Int,
        parser: Int,
        engine: Int,
        scanner: Int
    ): Int

    /** The chat list, newest first; Room re-runs it whenever a table it reads changes. */
    @Query(
        "SELECT id, masked_title, custom_name, updated_at, message_count, participant_count, parser_version, " +
            "engine_version, scanner_version FROM conversations ORDER BY updated_at DESC"
    )
    fun observeSummaries(): Flow<List<SummaryRow>>

    /** One page of a chat, in order, starting at [fromSequence]. */
    @Query(
        "SELECT id, sequence, local_time, precision, sender_alias, kind, masked_text FROM messages " +
            "WHERE chat_id = :chatId AND sequence >= :fromSequence ORDER BY sequence LIMIT :limit"
    )
    suspend fun page(chatId: String, fromSequence: Long, limit: Int): List<MessageRow>
}

internal class AliasKeyRow(val digest: ByteArray, val alias: String)

internal class ParticipantRow(val alias: String, val ordinal: Int)

internal class ParticipantNameRow(val alias: String, @ColumnInfo(name = "display_name") val displayName: String)

internal class ShownValueRow(val alias: String, val value: String)

internal class SummaryRow(
    val id: String,
    @ColumnInfo(name = "masked_title") val maskedTitle: String,
    @ColumnInfo(name = "custom_name") val customName: String?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "message_count") val messageCount: Int,
    @ColumnInfo(name = "participant_count") val participantCount: Int,
    @ColumnInfo(name = "parser_version") val parserVersion: Int,
    @ColumnInfo(name = "engine_version") val engineVersion: Int,
    @ColumnInfo(name = "scanner_version") val scannerVersion: Int
)

internal class MessageRow(
    val id: String,
    val sequence: Long,
    @ColumnInfo(name = "local_time") val localTime: String,
    val precision: String,
    @ColumnInfo(name = "sender_alias") val senderAlias: String?,
    val kind: String,
    @ColumnInfo(name = "masked_text") val maskedText: String
)
