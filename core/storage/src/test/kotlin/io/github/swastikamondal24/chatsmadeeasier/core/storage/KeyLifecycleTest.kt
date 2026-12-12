package io.github.swastikamondal24.chatsmadeeasier.core.storage

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Every row of the key-lifecycle table in [KeyLifecycle], plus crashes and races.
 * The rule checked throughout: a failure never deletes data and never makes a
 * new key for an existing database.
 */
class KeyLifecycleTest {
    private lateinit var dir: File
    private lateinit var files: StorageFiles
    private lateinit var protector: FakeKeyProtector
    private lateinit var lifecycle: KeyLifecycle

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("storage-test").toFile()
        files = StorageFiles(File(dir, "saved-chats"))
        protector = FakeKeyProtector()
        lifecycle = KeyLifecycle(files, protector)
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun unlocked(result: UnlockResult): UnlockResult.Unlocked {
        assertTrue("expected Unlocked, got $result", result is UnlockResult.Unlocked)
        return result as UnlockResult.Unlocked
    }

    private fun problem(result: UnlockResult): StorageProblem {
        assertTrue("expected Unavailable, got $result", result is UnlockResult.Unavailable)
        return (result as UnlockResult.Unavailable).problem
    }

    /** Stands in for SQLCipher creating the database file. */
    private fun createDatabaseFile(content: String = "encrypted pages") {
        files.directory.mkdirs()
        files.database.writeText(content)
    }

    @Test
    fun nothingIsCreatedUntilAsked() {
        assertEquals(UnlockResult.NotCreated, lifecycle.unlock(createIfMissing = false))
        assertFalse(files.directory.exists())
        assertTrue(protector.aliases().isEmpty())
    }

    @Test
    fun createThenReopenGivesTheSameKeyAndId() {
        val first = unlocked(lifecycle.unlock(createIfMissing = true))
        assertTrue(first.created)
        val firstKey = first.key.sqlcipherKey.copyOf()
        assertEquals(1, protector.aliases().size)
        assertTrue(files.envelope.exists())

        val second = unlocked(lifecycle.unlock(createIfMissing = false))
        assertFalse(second.created)
        assertArrayEquals(firstKey, second.key.sqlcipherKey)
        assertArrayEquals(first.databaseId, second.databaseId)
        assertEquals(1, protector.creations)
    }

    @Test
    fun databaseWithoutEnvelopeFailsClosedAndKeepsTheFile() {
        createDatabaseFile()
        assertEquals(StorageProblem.ENVELOPE_MISSING, problem(lifecycle.unlock(createIfMissing = true)))
        assertEquals("encrypted pages", files.database.readText())
        assertEquals("no new key over existing data", 0, protector.creations)
    }

    @Test
    fun malformedEnvelopeFailsClosed() {
        unlocked(lifecycle.unlock(createIfMissing = true))
        createDatabaseFile()
        val bytes = files.envelope.readBytes()
        files.envelope.writeBytes(bytes.copyOf(bytes.size - 3))
        assertEquals(StorageProblem.ENVELOPE_MALFORMED, problem(lifecycle.unlock(createIfMissing = true)))
        assertTrue(files.database.exists())
        assertEquals(1, protector.creations)
    }

    @Test
    fun missingWrappingKeyFailsClosed() {
        val alias = KeyEnvelope.decode(writeStore()).kekAlias
        protector.forget(alias)
        assertEquals(StorageProblem.WRAPPING_KEY_MISSING, problem(lifecycle.unlock(createIfMissing = true)))
        assertTrue(files.database.exists() && files.envelope.exists())
        assertEquals(1, protector.creations)
    }

    @Test
    fun invalidatedWrappingKeyFailsClosed() {
        val alias = KeyEnvelope.decode(writeStore()).kekAlias
        protector.invalidated += alias
        assertEquals(StorageProblem.WRAPPING_KEY_INVALIDATED, problem(lifecycle.unlock(createIfMissing = true)))
        assertTrue(files.database.exists())
    }

    @Test
    fun alteredEnvelopeFailsAuthentication() {
        val original = KeyEnvelope.decode(writeStore())
        // Point the envelope at another database id: GCM's AAD check must catch it.
        val forged = KeyEnvelope(ByteArray(16) { 1 }, original.kekAlias, original.iv, original.ciphertext)
        files.envelope.writeBytes(forged.encode())
        assertEquals(StorageProblem.KEY_AUTHENTICATION_FAILED, problem(lifecycle.unlock(createIfMissing = true)))
        // Flipped ciphertext bit.
        val ct = original.ciphertext.also { it[0] = (it[0].toInt() xor 1).toByte() }
        files.envelope.writeBytes(KeyEnvelope(original.databaseId, original.kekAlias, original.iv, ct).encode())
        assertEquals(StorageProblem.KEY_AUTHENTICATION_FAILED, problem(lifecycle.unlock(createIfMissing = true)))
    }

    @Test
    fun softwareOnlyKeysAreRefusedByDefault() {
        protector.backingForNewKeys = KeyBacking.SOFTWARE
        assertEquals(StorageProblem.INSECURE_KEY_STORAGE, problem(lifecycle.unlock(createIfMissing = true)))
        assertTrue("refused key is removed", protector.aliases().isEmpty())
        assertFalse(files.envelope.exists())

        val lenient = KeyLifecycle(files, protector, KeyPolicy(allowSoftwareKeys = true))
        assertEquals(KeyBacking.SOFTWARE, unlocked(lenient.unlock(createIfMissing = true)).backing)
    }

    @Test
    fun existingKeyReportedAsSoftwareIsRefusedButKept() {
        val alias = KeyEnvelope.decode(writeStore()).kekAlias
        protector.setBacking(alias, KeyBacking.UNKNOWN)
        assertEquals(StorageProblem.INSECURE_KEY_STORAGE, problem(lifecycle.unlock(createIfMissing = true)))
        assertTrue(protector.exists(alias))
    }

    @Test
    fun orphanKeyFromInterruptedCreationIsReplaced() {
        val orphan = KeyProtector.ALIAS_PREFIX + "deadbeefdeadbeef"
        protector.plantKey(orphan)
        assertEquals(UnlockResult.NotCreated, lifecycle.unlock(createIfMissing = false))
        unlocked(lifecycle.unlock(createIfMissing = true))
        assertFalse(protector.exists(orphan))
        assertEquals(1, protector.aliases().size)
    }

    @Test
    fun envelopeWithoutDatabaseContinuesCreation() {
        val created = unlocked(lifecycle.unlock(createIfMissing = true))
        assertFalse(files.databaseExists())
        val again = unlocked(lifecycle.unlock(createIfMissing = false))
        assertArrayEquals(created.databaseId, again.databaseId)
    }

    @Test
    fun keystoreOutageIsReportedAsRetryable() {
        writeStore()
        protector.unavailable = true
        val p = problem(lifecycle.unlock(createIfMissing = true))
        assertEquals(StorageProblem.KEYSTORE_UNAVAILABLE, p)
        assertTrue(p.retryMayHelp)
        protector.unavailable = false
        unlocked(lifecycle.unlock(createIfMissing = false))
    }

    @Test
    fun failedEnvelopeWriteLeavesNothingUsableAndRecovers() {
        val failing = object : StorageFiles(files.directory) {
            var fail = true

            override fun writeEnvelopeAtomically(bytes: ByteArray) {
                if (fail) throw IOException("disk full")
                super.writeEnvelopeAtomically(bytes)
            }
        }
        val l = KeyLifecycle(failing, protector)
        assertEquals(StorageProblem.IO_ERROR, problem(l.unlock(createIfMissing = true)))
        assertFalse(failing.envelope.exists())
        failing.fail = false
        unlocked(l.unlock(createIfMissing = true))
        assertEquals("the orphan key was cleaned up", 1, protector.aliases().size)
    }

    @Test
    fun resetRemovesKeysAndFilesAndStartsFresh() {
        val before = unlocked(lifecycle.unlock(createIfMissing = true))
        createDatabaseFile()
        File(files.directory, "chats.db-wal").writeText("wal")
        assertEquals(ResetResult.Completed, lifecycle.reset())
        assertTrue(files.leftovers().isEmpty())
        assertTrue(protector.aliases().isEmpty())
        assertFalse(files.hasResetMarker())
        assertEquals(UnlockResult.NotCreated, lifecycle.unlock(createIfMissing = false))
        val after = unlocked(lifecycle.unlock(createIfMissing = true))
        assertFalse(after.databaseId.contentEquals(before.databaseId))
    }

    @Test
    fun interruptedResetIsFinishedBeforeAnythingOpens() {
        val flaky = object : StorageFiles(files.directory) {
            var failDeletes = true

            override fun deleteDatabaseFiles(): Boolean = if (failDeletes) false else super.deleteDatabaseFiles()
        }
        val l = KeyLifecycle(flaky, protector)
        unlocked(l.unlock(createIfMissing = true))
        createDatabaseFile()
        val r = l.reset()
        assertTrue(r is ResetResult.Incomplete)
        assertEquals(listOf("chats.db"), (r as ResetResult.Incomplete).remainingFiles)
        assertTrue(flaky.hasResetMarker())
        // Keys went first, so the leftover file is already unreadable.
        assertTrue(protector.aliases().isEmpty())

        // While the reset cannot finish, nothing opens.
        assertEquals(StorageProblem.RESET_INCOMPLETE, problem(l.unlock(createIfMissing = true)))

        // "Next app start": deletion works again; the reset completes first.
        flaky.failDeletes = false
        assertEquals(UnlockResult.NotCreated, l.unlock(createIfMissing = false))
        assertFalse(flaky.hasResetMarker())
        assertFalse(files.database.exists())
    }

    @Test
    fun concurrentFirstSaveCreatesExactlyOneKey() {
        val threads = 8
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val results = Collections.synchronizedList(ArrayList<UnlockResult>())
        repeat(threads) {
            pool.execute {
                start.await()
                results += lifecycle.unlock(createIfMissing = true)
            }
        }
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))
        val unlocked = results.map { unlocked(it) }
        assertEquals(1, unlocked.count { it.created })
        assertEquals(1, protector.creations)
        assertEquals(1, unlocked.map { it.databaseId.toList() }.toSet().size)
    }

    @Test
    fun atomicWriteLeavesNoTemporaryFile() {
        unlocked(lifecycle.unlock(createIfMissing = true))
        assertEquals(listOf("dek.envelope"), files.directory.list()!!.sorted())
        File(files.directory, "dek.envelope.tmp").writeText("half")
        unlocked(lifecycle.unlock(createIfMissing = false))
        assertFalse(File(files.directory, "dek.envelope.tmp").exists())
    }

    /** Creates storage with a database file and returns the envelope bytes. */
    private fun writeStore(): ByteArray {
        unlocked(lifecycle.unlock(createIfMissing = true))
        createDatabaseFile()
        return files.envelope.readBytes()
    }
}
