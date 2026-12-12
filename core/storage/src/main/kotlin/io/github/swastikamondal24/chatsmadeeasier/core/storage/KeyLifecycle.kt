package io.github.swastikamondal24.chatsmadeeasier.core.storage

import java.io.IOException
import java.security.SecureRandom

/**
 * Why saved storage cannot be opened. Every value "fails closed": the app shows
 * a screen and keeps the files; nothing here ever deletes data, makes a new key
 * over an old database, or opens the database without encryption.
 *
 * @property retryMayHelp true for transient causes (key store busy, disk error).
 */
enum class StorageProblem(val retryMayHelp: Boolean) {
    /** A database exists but its key envelope is gone. The data cannot be decrypted. */
    ENVELOPE_MISSING(false),

    /** The envelope is not a valid version-1 envelope (truncated, altered, unknown version). */
    ENVELOPE_MALFORMED(false),

    /** The envelope names a Keystore key that no longer exists. */
    WRAPPING_KEY_MISSING(false),

    /** The Keystore key exists but the platform invalidated it. */
    WRAPPING_KEY_INVALIDATED(false),

    /** Unwrapping did not authenticate: wrong key, or the envelope was altered. */
    KEY_AUTHENTICATION_FAILED(false),

    /** The phone can only offer a software-backed key and policy refuses it ([KeyPolicy]). */
    INSECURE_KEY_STORAGE(false),

    /** The key store failed for another reason. */
    KEYSTORE_UNAVAILABLE(true),

    /** Reading or writing a storage file failed. */
    IO_ERROR(true),

    /** The key unwrapped, but SQLCipher could not read the database with it (wrong key or corruption). */
    DATABASE_UNREADABLE(false),

    /** The database's stored id differs from the envelope's: the two files do not belong together. */
    DATABASE_MISMATCH(false),

    /** The SQLCipher library did not load or did not report a cipher version. Never fall back to plain SQLite. */
    CIPHER_UNAVAILABLE(false),

    /** The schema is newer than this app understands (a downgrade). Data is kept for a newer app version. */
    UNSUPPORTED_SCHEMA(false),

    /** An earlier "delete all saved data" could not finish. */
    RESET_INCOMPLETE(true)
}

/** Result of [KeyLifecycle.unlock]. */
sealed interface UnlockResult {
    /**
     * The database key is ready. [created] is true if storage was set up just now.
     * The caller owns [key] and must [DatabaseKey.destroy] it after closing the database.
     */
    class Unlocked(val key: DatabaseKey, databaseId: ByteArray, val backing: KeyBacking, val created: Boolean) :
        UnlockResult {
        private val id = databaseId.copyOf()
        val databaseId: ByteArray get() = id.copyOf()

        override fun toString(): String = "Unlocked(backing=$backing, created=$created)"
    }

    /** No saved storage exists yet, and the caller did not ask to create it. */
    data object NotCreated : UnlockResult

    data class Unavailable(val problem: StorageProblem) : UnlockResult
}

/** Result of [KeyLifecycle.reset]. */
sealed interface ResetResult {
    data object Completed : ResetResult

    /** Some keys or files could not be removed; the reset marker stays, so the next start retries. */
    data class Incomplete(val remainingFiles: List<String>, val remainingKeys: Int) : ResetResult
}

/**
 * The key lifecycle as a small state machine. Pure Kotlin: no Android types, so
 * every branch is tested on the JVM with fakes (KeyLifecycleTest).
 *
 * | Found on disk                          | unlock(create = false)          | unlock(create = true)      |
 * |----------------------------------------|---------------------------------|----------------------------|
 * | reset marker                           | finish the reset first, then as below                        |
 * | nothing                                | NotCreated                      | new KEK, DEK, envelope     |
 * | KEK only (crash before envelope write) | NotCreated                      | delete orphan KEK, create  |
 * | envelope, no database                  | unwrap and continue (crash before the database was created; there was no data yet) |
 * | database, no envelope                  | Unavailable(ENVELOPE_MISSING), never regenerate               |
 * | envelope names a missing KEK           | Unavailable(WRAPPING_KEY_MISSING)                             |
 * | KEK invalidated / tag mismatch         | Unavailable(WRAPPING_KEY_INVALIDATED / KEY_AUTHENTICATION_FAILED) |
 * | KEK is software-only, policy refuses   | Unavailable(INSECURE_KEY_STORAGE)                             |
 *
 * Creation order is KEK, then envelope (atomic write, read back and unwrapped
 * once to prove it works), then the database. A crash between any two steps
 * lands in a row of the table that recovers without losing data.
 *
 * Storage is created lazily: only when the person first chooses to save a chat
 * (`create = true`), never on app start. "Analyse once" never creates anything.
 *
 * Thread-safe: every public call holds one lock, so two screens cannot create
 * two keys at once. The app has one process, so an in-process lock is enough.
 */
class KeyLifecycle(
    private val files: StorageFiles,
    private val protector: KeyProtector,
    private val policy: KeyPolicy = KeyPolicy(),
    private val random: SecureRandom = SecureRandom()
) {
    private val lock = Any()

    fun unlock(createIfMissing: Boolean): UnlockResult = synchronized(lock) {
        try {
            if (files.hasResetMarker() && finishReset() !is ResetResult.Completed) {
                return UnlockResult.Unavailable(StorageProblem.RESET_INCOMPLETE)
            }
            files.removeTemporaryFiles()
            val bytes = files.readEnvelope()
            when {
                bytes != null -> openExisting(bytes)
                files.databaseExists() -> UnlockResult.Unavailable(StorageProblem.ENVELOPE_MISSING)
                createIfMissing -> create()
                else -> UnlockResult.NotCreated
            }
        } catch (_: IOException) {
            UnlockResult.Unavailable(StorageProblem.IO_ERROR)
        } catch (e: KeyProtectorException) {
            UnlockResult.Unavailable(problemFor(e.kind))
        }
    }

    /**
     * Deletes all saved data: every KEK this app made, the envelope and the
     * database files. Irreversible. The caller must close the database first.
     *
     * A reset marker is written before anything is deleted and removed only
     * after checking that nothing is left, so a crash halfway is finished on the
     * next [unlock] or [reset] instead of leaving a half-deleted store.
     */
    fun reset(): ResetResult = synchronized(lock) {
        try {
            files.writeResetMarker()
        } catch (_: IOException) {
            return ResetResult.Incomplete(files.leftovers(), remainingKeysOrMinusOne())
        }
        finishReset()
    }

    private fun finishReset(): ResetResult {
        // Keys first: once they are gone, any surviving file fragment is unreadable.
        try {
            protector.aliases().forEach { protector.delete(it) }
        } catch (_: KeyProtectorException) {
            // Fall through: report what is left.
        }
        files.deleteEnvelope()
        files.removeTemporaryFiles()
        files.deleteDatabaseFiles()
        val remainingFiles = files.leftovers()
        val remainingKeys = remainingKeysOrMinusOne()
        return if (remainingFiles.isEmpty() && remainingKeys == 0 && files.clearResetMarker()) {
            ResetResult.Completed
        } else {
            ResetResult.Incomplete(remainingFiles, remainingKeys)
        }
    }

    /** -1 when the key store cannot even be listed. */
    private fun remainingKeysOrMinusOne(): Int = try {
        protector.aliases().size
    } catch (_: KeyProtectorException) {
        -1
    }

    private fun openExisting(bytes: ByteArray): UnlockResult {
        val envelope = try {
            KeyEnvelope.decode(bytes)
        } catch (_: KeyEnvelope.MalformedException) {
            return UnlockResult.Unavailable(StorageProblem.ENVELOPE_MALFORMED)
        }
        if (!protector.exists(envelope.kekAlias)) return UnlockResult.Unavailable(StorageProblem.WRAPPING_KEY_MISSING)
        val backing = protector.backing(envelope.kekAlias)
        if (!policy.accepts(backing)) return UnlockResult.Unavailable(StorageProblem.INSECURE_KEY_STORAGE)
        val dek = protector.open(envelope.kekAlias, envelope.iv, envelope.ciphertext, envelope.aad())
        if (dek.size != KeyEnvelope.DEK_BYTES) {
            dek.fill(0)
            return UnlockResult.Unavailable(StorageProblem.ENVELOPE_MALFORMED)
        }
        return UnlockResult.Unlocked(DatabaseKey.fromRaw(dek), envelope.databaseId, backing, created = false)
    }

    private fun create(): UnlockResult {
        // No envelope and no database, so no data depends on any existing KEK:
        // remove leftovers of an interrupted creation instead of reusing them.
        protector.aliases().forEach { protector.delete(it) }

        val alias = KeyProtector.ALIAS_PREFIX + hex(randomBytes(8))
        val backing = protector.create(alias, policy.preferStrongBox)
        if (!policy.accepts(backing)) {
            protector.delete(alias)
            return UnlockResult.Unavailable(StorageProblem.INSECURE_KEY_STORAGE)
        }
        val databaseId = randomBytes(KeyEnvelope.DATABASE_ID_BYTES)
        val dek = randomBytes(KeyEnvelope.DEK_BYTES)
        try {
            val aad = KeyEnvelope.aadFor(databaseId, alias)
            val sealed = protector.seal(alias, dek, aad)
            val envelope = KeyEnvelope(databaseId, alias, sealed.iv, sealed.ciphertext)
            files.writeEnvelopeAtomically(envelope.encode())

            // Read back and unwrap once: a key store that wraps but cannot unwrap
            // must be caught now, before any chat is saved under this key.
            val stored = files.readEnvelope()?.let { KeyEnvelope.decode(it) }
                ?: throw IOException("envelope vanished after writing")
            val check = protector.open(stored.kekAlias, stored.iv, stored.ciphertext, stored.aad())
            val matches = check.contentEquals(dek)
            check.fill(0)
            if (!matches) return UnlockResult.Unavailable(StorageProblem.KEY_AUTHENTICATION_FAILED)
            return UnlockResult.Unlocked(DatabaseKey.fromRaw(dek), databaseId, backing, created = true)
        } catch (_: KeyEnvelope.MalformedException) {
            return UnlockResult.Unavailable(StorageProblem.ENVELOPE_MALFORMED)
        } finally {
            dek.fill(0)
        }
    }

    private fun randomBytes(n: Int): ByteArray = ByteArray(n).also { random.nextBytes(it) }

    private fun problemFor(kind: KeyProtectorException.Kind): StorageProblem = when (kind) {
        KeyProtectorException.Kind.MISSING -> StorageProblem.WRAPPING_KEY_MISSING
        KeyProtectorException.Kind.INVALIDATED -> StorageProblem.WRAPPING_KEY_INVALIDATED
        KeyProtectorException.Kind.AUTHENTICATION_FAILED -> StorageProblem.KEY_AUTHENTICATION_FAILED
        KeyProtectorException.Kind.UNAVAILABLE -> StorageProblem.KEYSTORE_UNAVAILABLE
    }

    private companion object {
        fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
    }
}
