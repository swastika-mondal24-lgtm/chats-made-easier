package io.github.swastikamondal24.chatsmadeeasier.core.storage

import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.RoomDatabase

/**
 * The Room database. `abstract`: KSP generates the implementation
 * (`ChatDatabase_Impl`) at build time, with all SQL checked against the
 * entities. Opened only by [EncryptedDatabaseOpener], always through SQLCipher.
 *
 * `exportSchema = true` writes schemas/\u2026/1.json, which is committed, so a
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
        ScanFindingCountEntity::class
    ],
    version = ChatDatabase.SCHEMA_VERSION,
    exportSchema = true
)
internal abstract class ChatDatabase : RoomDatabase() {
    abstract fun metaDao(): MetaDao

    abstract fun conversationDao(): ConversationDao

    companion object {
        const val SCHEMA_VERSION = 1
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

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertFindingCounts(rows: List<ScanFindingCountEntity>)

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
            "(SELECT COUNT(*) FROM scan_findings WHERE chat_id = :chatId)"
    )
    suspend fun rowsBelongingTo(chatId: String): Int
}
