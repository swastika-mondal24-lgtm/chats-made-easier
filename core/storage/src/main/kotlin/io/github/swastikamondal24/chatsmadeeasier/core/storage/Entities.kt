package io.github.swastikamondal24.chatsmadeeasier.core.storage

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index

/*
 * The table layout (schema version 3: version 1, plus participants.display_name
 * in 2, plus conversations.custom_name and shown_values in 3). Room turns each annotated class into a
 * CREATE TABLE statement and checks every query against it when the app
 * compiles. Python analogy: an ORM model class (SQLAlchemy's declarative
 * classes), except the SQL is checked at build time, not at run time.
 *
 * Everything here is `internal`: no screen can reach a table, a DAO or a row.
 * The only way in is the repository (step 8b), which accepts only verified,
 * masked conversations. Columns use plain types (String, Long, ByteArray) so
 * no type converters are needed and the stored form is obvious.
 *
 * What is deliberately NOT stored:
 * - numbers or any other tag-map value (the identity vault is deferred;
 *   ADR 0013). The exceptions, each chosen by the person: the display names
 *   of the chat's members (participants.display_name, step 9b, ADR 0015) and
 *   the names of people mentioned and the links (shown_values, step 13c,
 *   ADR 0021). All are shown on screen only and never part of message text
 *   or analysis. Phone numbers, emails, ID numbers and secrets never are,
 * - text of residual findings (only counts per category and severity),
 * - anything from an "Analyse once" chat.
 *
 * Every table that belongs to a chat references `conversations(id)` with
 * ON DELETE CASCADE, so deleting a conversation row deletes everything derived
 * from it in the same statement.
 */

/** Facts about the database itself, such as the id that binds it to its key envelope. */
@Entity(tableName = "storage_meta", primaryKeys = ["key"])
internal class StorageMetaEntity(val key: String, val value: ByteArray)

@Entity(tableName = "conversations", primaryKeys = ["id"])
internal class ConversationEntity(
    /** ChatId: a random UUID, never derived from content. */
    val id: String,
    @ColumnInfo(name = "masked_title") val maskedTitle: String,
    /** Milliseconds since the epoch, phone clock. */
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /** Increases on every committed change; a merge rechecks it before writing. */
    val revision: Long,
    /** SAVED only for now; the column exists so a later retention mode needs no migration. */
    @ColumnInfo(name = "storage_mode") val storageMode: String,
    @ColumnInfo(name = "message_count") val messageCount: Int,
    @ColumnInfo(name = "participant_count") val participantCount: Int,
    /** Versions of the tools that produced the stored text, so a policy change can mark it for re-checking. */
    @ColumnInfo(name = "parser_version") val parserVersion: Int,
    @ColumnInfo(name = "engine_version") val engineVersion: Int,
    @ColumnInfo(name = "scanner_version") val scannerVersion: Int,
    /** VERIFIED, or NEEDS_REVERIFICATION after a privacy policy change. */
    @ColumnInfo(name = "verification_status") val verificationStatus: String,
    /**
     * This chat's own random 32-byte secret for keyed digests (alias continuity
     * and duplicate detection). Per chat, so the same person or message gives
     * unrelated digests in two chats; deleted with the chat.
     */
    @ColumnInfo(name = "digest_secret") val digestSecret: ByteArray,
    /**
     * The name the person gave the chat (step 13c), or null for the default
     * title built from members' names. Their own words, so it may hold a real
     * name: shown on screen only, never sent to analysis.
     */
    @ColumnInfo(name = "custom_name") val customName: String? = null
)

@Entity(
    tableName = "participants",
    primaryKeys = ["chat_id", "alias"],
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["chat_id"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
internal class ParticipantEntity(
    @ColumnInfo(name = "chat_id") val chatId: String,
    /** PERSON_n. Never a real name. */
    val alias: String,
    /** Order of first appearance, for stable lists and colours. */
    val ordinal: Int,
    /**
     * The member's name as it appeared in the export, for the screen only
     * (step 9b, ADR 0015). Null for chats saved before 9b. Never copied into
     * message text, digests or anything sent to analysis.
     */
    @ColumnInfo(name = "display_name") val displayName: String? = null
)

@Entity(
    tableName = "import_batches",
    primaryKeys = ["id"],
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["chat_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["chat_id", "source_digest"], unique = true)]
)
internal class ImportBatchEntity(
    /** Random UUID chosen before the save starts, so a retried save is recognised (idempotent). */
    val id: String,
    @ColumnInfo(name = "chat_id") val chatId: String,
    /** Keyed digest of the transcript's SHA-256: the exact same file imported twice is a no-op. */
    @ColumnInfo(name = "source_digest") val sourceDigest: ByteArray,
    @ColumnInfo(name = "imported_at") val importedAt: Long,
    @ColumnInfo(name = "parser_version") val parserVersion: Int,
    /** NEW, APPEND, REPLACE or KEEP_SEPARATE. */
    val mode: String,
    @ColumnInfo(name = "messages_added") val messagesAdded: Int,
    @ColumnInfo(name = "messages_matched") val messagesMatched: Int
)

@Entity(
    tableName = "messages",
    primaryKeys = ["id"],
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["chat_id"],
            onDelete = ForeignKey.CASCADE
        ),
        // Composite key: the sender must be a participant of the SAME chat.
        // A NULL sender (system events) is allowed by SQL's foreign-key rules.
        ForeignKey(
            entity = ParticipantEntity::class,
            parentColumns = ["chat_id", "alias"],
            childColumns = ["chat_id", "sender_alias"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = ImportBatchEntity::class,
            parentColumns = ["id"],
            childColumns = ["batch_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        // Chat history in order, and no two messages at the same position.
        Index(value = ["chat_id", "sequence"], unique = true),
        Index(value = ["chat_id", "sender_alias"]),
        Index(value = ["batch_id"])
    ]
)
internal class MessageEntity(
    val id: String,
    @ColumnInfo(name = "chat_id") val chatId: String,
    /** Position in the chat, 0-based and gap-free. Keeps the export's order for same-minute messages. */
    val sequence: Long,
    /** Wall-clock time from the export (ISO-8601, no time zone: the export has none and we do not invent one). */
    @ColumnInfo(name = "local_time") val localTime: String,
    /** MINUTE or SECOND. */
    val precision: String,
    @ColumnInfo(name = "sender_alias") val senderAlias: String?,
    /** MessageKind name. */
    val kind: String,
    /** Masked text that passed the residual scan. The only message text ever stored. */
    @ColumnInfo(name = "masked_text") val maskedText: String,
    @ColumnInfo(name = "parse_status") val parseStatus: String,
    @ColumnInfo(name = "parser_version") val parserVersion: Int,
    @ColumnInfo(name = "batch_id") val batchId: String,
    /**
     * Keyed digest of the message for matching overlapping re-imports. NOT
     * unique: the same person can send "Yes" twice in one minute, and both
     * must be kept. Matching is by aligned runs of digests (step 8b).
     */
    @ColumnInfo(name = "content_digest") val contentDigest: ByteArray
)

/** Keyed digest of a real identity, mapped to its alias, so a re-import keeps the same aliases without storing names. */
@Entity(
    tableName = "alias_keys",
    primaryKeys = ["chat_id", "digest"],
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["chat_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["chat_id", "alias"], unique = true)]
)
internal class AliasKeyEntity(
    @ColumnInfo(name = "chat_id") val chatId: String,
    /** HMAC-SHA256(chat secret, length-prefixed(type, canonicalisation version, canonical value)). */
    val digest: ByteArray,
    val alias: String,
    /** PiiType name, for example PERSON or PHONE. */
    @ColumnInfo(name = "entity_type") val entityType: String,
    @ColumnInfo(name = "canonical_version") val canonicalVersion: Int
)

/** Residual-scan results as counts only: never the matched text, never a position in a message. */
@Entity(
    tableName = "scan_findings",
    primaryKeys = ["batch_id", "category", "severity"],
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["chat_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = ImportBatchEntity::class,
            parentColumns = ["id"],
            childColumns = ["batch_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["chat_id"])]
)
internal class ScanFindingCountEntity(
    @ColumnInfo(name = "chat_id") val chatId: String,
    @ColumnInfo(name = "batch_id") val batchId: String,
    val category: String,
    val severity: String,
    val count: Int,
    @ColumnInfo(name = "scanner_version") val scannerVersion: Int
)

/**
 * A value the screen shows in place of a tag in a saved chat (step 13c,
 * ADR 0021): the name of a person mentioned (PERSON_n) or a link (URL_n).
 * Members' own names stay in participants.display_name. Saved because the
 * person chose "Keep links and names"; the store accepts no other tag family,
 * so phone numbers, emails, ID numbers and secrets cannot get here.
 * Never copied into message text, digests or anything sent to analysis.
 */
@Entity(
    tableName = "shown_values",
    primaryKeys = ["chat_id", "alias"],
    foreignKeys = [
        ForeignKey(
            entity = ConversationEntity::class,
            parentColumns = ["id"],
            childColumns = ["chat_id"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
internal class ShownValueEntity(
    @ColumnInfo(name = "chat_id") val chatId: String,
    /** PERSON_n or URL_n. */
    val alias: String,
    /** NAME or LINK. */
    val kind: String,
    val value: String
)
