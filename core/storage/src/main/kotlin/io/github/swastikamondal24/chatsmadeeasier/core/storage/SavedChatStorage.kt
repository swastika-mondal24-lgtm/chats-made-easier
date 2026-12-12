package io.github.swastikamondal24.chatsmadeeasier.core.storage

import android.annotation.SuppressLint
import android.content.Context
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What [SavedChatStorage.open] found. */
sealed interface StorageOpenResult {
    /** Storage is open. [backing] is where the wrapping key really lives (for the settings screen). */
    class Opened internal constructor(val backing: KeyBacking, val cipherVersion: String, val created: Boolean) :
        StorageOpenResult {
        override fun toString(): String = "Opened(backing=$backing, created=$created)"
    }

    /** Nothing has been saved yet. Normal on first use; nothing is created until the person saves a chat. */
    data object NotCreated : StorageOpenResult

    /** Storage exists but cannot be opened. Files are kept; see [StorageProblem]. */
    data class Unavailable(val problem: StorageProblem) : StorageOpenResult
}

/**
 * The single owner of saved-chat storage in the app process.
 *
 * - One instance per process ([forApp]), so the database is opened once and
 *   every screen shares it (Room expects one instance per file).
 * - All work runs off the main thread (Dispatchers.IO), and one Mutex orders
 *   open, close and delete-all, so "delete everything" cannot race a save.
 * - Opening never creates storage unless asked (`createIfMissing`), and never
 *   resets anything on failure: problems come back as [StorageOpenResult.Unavailable].
 * - [close] closes the database and then destroys the in-memory key copy we
 *   hold. Step 9's app lock will call it when the app is locked.
 *
 * Saving chats is NOT enabled in the app yet (ADR 0013): the repository arrives
 * in step 8b, and no screen calls this class until step 9, after the
 * encrypted-path tests pass in CI and on the S24+.
 */
class SavedChatStorage internal constructor(
    context: Context,
    internal val files: StorageFiles,
    private val lifecycle: KeyLifecycle
) {
    // Always the application context, which lives as long as the process, so the
    // process-wide instance below cannot leak an Activity.
    private val context: Context = context.applicationContext
    private val mutex = Mutex()
    private var database: ChatDatabase? = null
    private var key: DatabaseKey? = null
    private var opened: StorageOpenResult.Opened? = null

    suspend fun open(createIfMissing: Boolean): StorageOpenResult = mutex.withLock {
        opened?.let { return it }
        withContext(Dispatchers.IO) {
            when (val unlock = lifecycle.unlock(createIfMissing)) {
                UnlockResult.NotCreated -> StorageOpenResult.NotCreated

                is UnlockResult.Unavailable -> StorageOpenResult.Unavailable(unlock.problem)

                is UnlockResult.Unlocked -> {
                    when (val r = EncryptedDatabaseOpener.open(context, files, unlock.key, unlock.databaseId)) {
                        is EncryptedDatabaseOpener.Result.Failed -> {
                            unlock.key.destroy()
                            StorageOpenResult.Unavailable(r.problem)
                        }

                        is EncryptedDatabaseOpener.Result.Opened -> {
                            database = r.database
                            key = unlock.key
                            StorageOpenResult.Opened(unlock.backing, r.cipherVersion, unlock.created).also {
                                opened = it
                            }
                        }
                    }
                }
            }
        }
    }

    /** Closes the database and wipes our copy of the key. Safe to call when already closed. */
    suspend fun close() = mutex.withLock { withContext(Dispatchers.IO) { closeLocked() } }

    /**
     * Deletes ALL saved chats and keys. Irreversible. Does not touch the
     * person's WhatsApp chats or export files, only this app's saved copies.
     */
    suspend fun deleteAll(): ResetResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            closeLocked()
            lifecycle.reset()
        }
    }

    /** For the repository (step 8b) and tests: the open database, or null. */
    internal suspend fun <T> withDatabase(block: suspend (ChatDatabase) -> T): T? =
        mutex.withLock { database?.let { block(it) } }

    private fun closeLocked() {
        database?.close()
        database = null
        opened = null
        // Only after the database (and with it every pooled connection) is closed.
        key?.destroy()
        key = null
    }

    companion object {
        // Lint's StaticFieldLeak warns about any Context reachable from a static
        // field. This one is the application context (see `context` above).
        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: SavedChatStorage? = null

        /** The process-wide instance. Files live in noBackupFilesDir, which backups and device transfer skip. */
        fun forApp(context: Context): SavedChatStorage = instance ?: synchronized(this) {
            instance ?: create(context.applicationContext, KeyPolicy()).also { instance = it }
        }

        /**
         * A separate store for the debug speed test (step 10, ADR 0016): its own
         * folder and its own Keystore alias namespace, so running, failing or
         * resetting the speed test can never touch the person's saved chats.
         * Only synthetic chats go in it. Not a process-wide instance: the caller
         * deletes it with [deleteAll] when the run ends.
         */
        @SpeedTestOnly
        fun forSpeedTest(context: Context, policy: KeyPolicy = KeyPolicy()): SavedChatStorage =
            create(context.applicationContext, policy, SPEED_TEST_DIRECTORY, KeyProtector.SPEED_TEST_ALIAS_PREFIX)

        internal fun create(
            context: Context,
            policy: KeyPolicy,
            directoryName: String = DIRECTORY,
            aliasPrefix: String = KeyProtector.ALIAS_PREFIX
        ): SavedChatStorage {
            val files = StorageFiles(File(context.noBackupFilesDir, directoryName))
            return SavedChatStorage(context, files, KeyLifecycle(files, KeystoreKeyProtector(aliasPrefix), policy))
        }

        private const val DIRECTORY = "saved-chats"
        private const val SPEED_TEST_DIRECTORY = "speed-test"
    }
}
