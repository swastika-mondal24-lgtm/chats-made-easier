package io.github.swastikamondal24.chatsmadeeasier.core.storage

import android.content.Context
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase as PlainSqlite
import android.util.Log
import androidx.room3.useReaderConnection
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.security.SecureRandom
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The production encryption path on a real Android runtime: SQLCipher's native
 * library, Android Keystore, Room 3 and the files on disk. Runs on the CI
 * emulators (API 29 and a 16 KB page-size API 35 image) and on the S24+.
 *
 * All data is synthetic. The "canary" is a random marker that must never be
 * found in plain bytes on disk.
 */
@RunWith(AndroidJUnit4::class)
class EncryptedStorageTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var storage: SavedChatStorage
    private val canary = "CANARY-" + UUID.randomUUID().toString()

    @Before
    fun setUp() {
        // Emulators often report software-backed keys; the policy that refuses
        // them is covered by the JVM tests and by the S24+ check (KeyBacking logged below).
        storage = SavedChatStorage.create(context, KeyPolicy(allowSoftwareKeys = true), "test-" + UUID.randomUUID())
    }

    @After
    fun tearDown() = runBlocking<Unit> {
        storage.deleteAll()
        storage.files.directory.deleteRecursively()
    }

    private fun opened(result: StorageOpenResult): StorageOpenResult.Opened {
        if (result !is StorageOpenResult.Opened) {
            throw AssertionError("expected Opened, got $result", EncryptedDatabaseOpener.lastFailure)
        }
        return result as StorageOpenResult.Opened
    }

    private suspend fun db(): ChatDatabase = storage.withDatabase { it } ?: error("storage not open")

    private suspend fun insertChat(chatId: String, text: String, sender: String? = "PERSON_1") {
        val dao = db().conversationDao()
        val now = System.currentTimeMillis()
        dao.insertConversation(
            ConversationEntity(
                id = chatId, maskedTitle = "Chat with PERSON_1", createdAt = now, updatedAt = now, revision = 1,
                storageMode = "SAVED", messageCount = 1, participantCount = 1, parserVersion = 1, engineVersion = 1,
                scannerVersion = 1, verificationStatus = "VERIFIED", digestSecret = ByteArray(32) { 3 }
            )
        )
        dao.insertParticipants(listOf(ParticipantEntity(chatId, "PERSON_1", 0)))
        val batch = UUID.randomUUID().toString()
        dao.insertBatch(ImportBatchEntity(batch, chatId, ByteArray(32) { 5 }, now, 1, "NEW", 1, 0))
        dao.insertMessages(
            listOf(
                MessageEntity(
                    id = UUID.randomUUID().toString(), chatId = chatId, sequence = 0, localTime = "2026-03-04T10:30",
                    precision = "MINUTE", senderAlias = sender, kind = "TEXT", maskedText = text, parseStatus = "VALID",
                    parserVersion = 1, batchId = batch, contentDigest = ByteArray(32) { 9 }
                )
            )
        )
        dao.insertAliasKeys(listOf(AliasKeyEntity(chatId, ByteArray(32) { 7 }, "PERSON_1", "PERSON", 1)))
        dao.insertFindingCounts(listOf(ScanFindingCountEntity(chatId, batch, "PHONE", "LOW", 2, 1)))
    }

    /**
     * Step 10: the debug speed test has its own store. Creating and deleting it
     * must leave the saved-chats key alone (a reset deletes every key in its
     * own namespace, so a shared namespace would wipe the person's chats).
     */
    @Test
    fun speedTestStoreNeverTouchesTheSavedChatsKey() = runBlocking {
        opened(storage.open(createIfMissing = true))
        val speed = SavedChatStorage.create(
            context,
            KeyPolicy(allowSoftwareKeys = true),
            "speed-" + UUID.randomUUID(),
            KeyProtector.SPEED_TEST_ALIAS_PREFIX
        )
        try {
            opened(speed.open(createIfMissing = true))
            assertEquals(ResetResult.Completed, speed.deleteAll())
        } finally {
            speed.files.directory.deleteRecursively()
        }
        storage.close()
        val again = opened(storage.open(createIfMissing = false))
        assertFalse("the saved-chats store must reopen, not be recreated", again.created)
    }

    @Test
    fun createSaveCloseAndReopen() = runBlocking<Unit> {
        assertEquals(StorageOpenResult.NotCreated, storage.open(createIfMissing = false))
        val first = opened(storage.open(createIfMissing = true))
        assertTrue(first.created)
        Log.i(TAG, "key backing=${first.backing}, cipher=${first.cipherVersion}")
        assertTrue("SQLCipher 4.x expected", first.cipherVersion.startsWith("4."))

        val chat = UUID.randomUUID().toString()
        insertChat(chat, "hello $canary")
        storage.close()

        val second = opened(storage.open(createIfMissing = false))
        assertFalse(second.created)
        assertEquals(listOf("hello $canary"), db().conversationDao().maskedTexts(chat, 10))
    }

    @Test
    fun filesOnDiskAreEncrypted() = runBlocking<Unit> {
        opened(storage.open(createIfMissing = true))
        insertChat(UUID.randomUUID().toString(), "text $canary")
        // While open (WAL and journal may exist) and after close.
        assertNoCanaryOnDisk()
        storage.close()
        assertNoCanaryOnDisk()

        val header = storage.files.database.inputStream().use { input -> ByteArray(16).also { input.read(it) } }
        assertFalse(
            "plain SQLite header found",
            header.contentEquals("SQLite format 3".toByteArray(Charsets.US_ASCII) + byteArrayOf(0))
        )
    }

    private fun assertNoCanaryOnDisk() {
        val needle = canary.toByteArray(Charsets.UTF_8)
        val files = storage.files.directory.listFiles().orEmpty()
        assertTrue(files.isNotEmpty())
        for (file in files) {
            assertFalse("canary in plain bytes of ${file.name}", contains(file.readBytes(), needle))
        }
    }

    private fun contains(haystack: ByteArray, needle: ByteArray): Boolean {
        outer@ for (i in 0..haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) continue@outer
            return true
        }
        return false
    }

    @Test
    fun plainSqliteCannotReadTheDatabase() = runBlocking<Unit> {
        opened(storage.open(createIfMissing = true))
        insertChat(UUID.randomUUID().toString(), "text")
        storage.close()
        try {
            PlainSqlite.openDatabase(storage.files.database.path, null, PlainSqlite.OPEN_READONLY).use { plain ->
                plain.rawQuery("SELECT count(*) FROM sqlite_master", null).use { it.moveToFirst() }
            }
            fail("Android's built-in SQLite read the encrypted file")
        } catch (_: SQLException) {
            // expected: "file is not a database"
        }
    }

    @Test
    fun wrongKeyIsRejectedAndTheFileIsUntouched() = runBlocking<Unit> {
        opened(storage.open(createIfMissing = true))
        insertChat(UUID.randomUUID().toString(), "text")
        storage.close()
        val before = storage.files.database.readBytes()

        val wrong = DatabaseKey.fromRaw(ByteArray(32).also { SecureRandom().nextBytes(it) })
        val result = EncryptedDatabaseOpener.open(context, storage.files, wrong, ByteArray(16))
        wrong.destroy()
        assertEquals(EncryptedDatabaseOpener.Result.Failed(StorageProblem.DATABASE_UNREADABLE), result)
        assertArrayEquals(before, storage.files.database.readBytes())

        // The right key still works afterwards.
        opened(storage.open(createIfMissing = false))
    }

    @Test
    fun cipherIntegrityCheckPasses() = runBlocking<Unit> {
        opened(storage.open(createIfMissing = true))
        insertChat(UUID.randomUUID().toString(), "text")
        // cipher_integrity_check returns one row per problem; none means every page's HMAC verified.
        val problems = db().useReaderConnection { connection ->
            connection.usePrepared("PRAGMA cipher_integrity_check") { statement ->
                var n = 0
                while (statement.step()) n++
                n
            }
        }
        assertEquals(0, problems)
    }

    @Test
    fun deletingAConversationCascadesToEveryTable() = runBlocking<Unit> {
        opened(storage.open(createIfMissing = true))
        val keep = UUID.randomUUID().toString()
        val drop = UUID.randomUUID().toString()
        insertChat(keep, "keep")
        insertChat(drop, "drop")
        val dao = db().conversationDao()
        assertEquals(5, dao.rowsBelongingTo(drop))
        assertEquals(1, dao.deleteConversation(drop))
        assertEquals(0, dao.rowsBelongingTo(drop))
        assertEquals(5, dao.rowsBelongingTo(keep))
    }

    @Test
    fun senderMustBeAParticipantOfTheSameChat() = runBlocking<Unit> {
        opened(storage.open(createIfMissing = true))
        insertChat(UUID.randomUUID().toString(), "a")
        // Repeat so several pooled connections are likely used; each must enforce foreign keys.
        repeat(4) {
            try {
                insertChat(UUID.randomUUID().toString(), "b", sender = "PERSON_2")
                fail("message from a non-participant was stored")
            } catch (_: SQLException) {
                // expected: FOREIGN KEY constraint failed
            }
        }
    }

    @Test
    fun missingEnvelopeFailsClosedAndKeepsData() = runBlocking<Unit> {
        opened(storage.open(createIfMissing = true))
        insertChat(UUID.randomUUID().toString(), "text")
        storage.close()
        assertTrue(storage.files.envelope.delete())
        assertEquals(
            StorageOpenResult.Unavailable(StorageProblem.ENVELOPE_MISSING),
            storage.open(createIfMissing = true)
        )
        assertTrue(storage.files.database.exists())
    }

    @Test
    fun deleteAllDestroysKeysSoASurvivingCopyCannotBeOpened() = runBlocking<Unit> {
        opened(storage.open(createIfMissing = true))
        insertChat(UUID.randomUUID().toString(), "text $canary")
        storage.close()
        // Simulate a copy of the encrypted file that survived (flash remnants, a stray copy).
        val survivor = File(context.cacheDir, "survivor-" + UUID.randomUUID())
        storage.files.database.copyTo(survivor)
        try {
            assertEquals(ResetResult.Completed, storage.deleteAll())
            assertTrue(storage.files.leftovers().isEmpty())
            assertTrue(KeystoreKeyProtector().aliases().isEmpty())

            // New storage, new key: the old file is unreadable with anything the app still holds.
            opened(storage.open(createIfMissing = true))
            storage.close()
            survivor.copyTo(storage.files.database, overwrite = true)
            val reopened = storage.open(createIfMissing = false)
            assertTrue(
                "old copy must not open: $reopened",
                reopened == StorageOpenResult.Unavailable(StorageProblem.DATABASE_UNREADABLE) ||
                    reopened == StorageOpenResult.Unavailable(StorageProblem.DATABASE_MISMATCH)
            )
        } finally {
            survivor.delete()
        }
    }

    @Test
    fun keystoreWrapAuthenticatesAndDeleteRemovesTheKey() {
        val protector = KeystoreKeyProtector()
        val alias = KeyProtector.ALIAS_PREFIX + "testonly" + System.nanoTime()
        val backing = protector.create(alias, preferStrongBox = true)
        Log.i(TAG, "new KEK backing=$backing")
        try {
            val secret = ByteArray(32) { it.toByte() }
            val sealed = protector.seal(alias, secret, byteArrayOf(1, 2, 3))
            assertEquals(12, sealed.iv.size)
            assertArrayEquals(secret, protector.open(alias, sealed.iv, sealed.ciphertext, byteArrayOf(1, 2, 3)))
            val again = protector.seal(alias, secret, byteArrayOf(1, 2, 3))
            assertFalse("IV reused", again.iv.contentEquals(sealed.iv))
            try {
                protector.open(alias, sealed.iv, sealed.ciphertext, byteArrayOf(9))
                fail("altered AAD accepted")
            } catch (e: KeyProtectorException) {
                assertEquals(KeyProtectorException.Kind.AUTHENTICATION_FAILED, e.kind)
            }
        } finally {
            protector.delete(alias)
        }
        assertFalse(protector.exists(alias))
    }

    private companion object {
        const val TAG = "EncryptedStorageTest"
    }
}
