package io.github.swastikamondal24.chatsmadeeasier.core.storage

import android.content.Context
import android.database.SQLException
import android.database.sqlite.SQLiteException
import androidx.room3.Room
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import net.zetetic.database.DatabaseErrorHandler
import net.zetetic.database.sqlcipher.SQLiteConnection as CipherConnection
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteDatabaseHook
import net.zetetic.database.sqlcipher.driver.SQLCipherConnection

/*
 * Exceptions: on Android, androidx.sqlite's SQLiteException is a typealias of
 * android.database.SQLException, and SQLCipher throws subclasses of it, so one
 * catch covers both.
 */

/**
 * Opens [ChatDatabase] through SQLCipher, and only through SQLCipher.
 *
 * There is no code path that opens the database with Android's built-in
 * (unencrypted) SQLite: if SQLCipher fails to load, the result is
 * [StorageProblem.CIPHER_UNAVAILABLE], never a plaintext fallback.
 *
 * Before Room touches the file, a pre-check connection proves three things,
 * each with its own typed failure instead of a generic crash:
 * 1. SQLCipher is really active (`PRAGMA cipher_version` answers).
 * 2. The key decrypts the file (reading `sqlite_schema` fails otherwise).
 * 3. The schema version is not newer than this app (no downgrade).
 * After Room opens, the database id stored inside must match the envelope's.
 */
internal object EncryptedDatabaseOpener {
    sealed interface Result {
        class Opened(val database: ChatDatabase, val cipherVersion: String) : Result

        data class Failed(val problem: StorageProblem) : Result
    }

    private const val META_DATABASE_ID = "database_id"

    @Volatile
    private var cipherLoaded = false

    /**
     * The exception behind the last DATABASE_UNREADABLE, kept for tests and
     * debugging only. Never logged or shown: SQLite messages can quote SQL.
     */
    @Volatile
    internal var lastFailure: Throwable? = null

    /** Loads SQLCipher's native library once. False if it is missing (for example an unsupported CPU type). */
    @Synchronized
    fun loadCipher(): Boolean {
        if (cipherLoaded) return true
        return try {
            System.loadLibrary("sqlcipher")
            cipherLoaded = true
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    suspend fun open(context: Context, files: StorageFiles, key: DatabaseKey, databaseId: ByteArray): Result {
        if (!loadCipher()) return Result.Failed(StorageProblem.CIPHER_UNAVAILABLE)
        val fresh = !files.databaseExists()
        if (fresh && !files.directory.isDirectory && !files.directory.mkdirs()) {
            return Result.Failed(StorageProblem.IO_ERROR)
        }
        val driver = CipherDriver(key)

        val cipherVersion = try {
            driver.open(files.database.absolutePath).use { connection ->
                val version = connection.text("PRAGMA cipher_version")?.takeIf { it.isNotBlank() }
                    ?: return Result.Failed(StorageProblem.CIPHER_UNAVAILABLE)
                // Fails with "file is not a database" if the key is wrong or the file is damaged.
                connection.text("SELECT count(*) FROM sqlite_schema")
                val schema = connection.text("PRAGMA user_version")?.toIntOrNull() ?: 0
                if (schema > ChatDatabase.SCHEMA_VERSION) return Result.Failed(StorageProblem.UNSUPPORTED_SCHEMA)
                version
            }
        } catch (e: SQLException) {
            // Wrong key, damaged file, or not a database at all. The file is left untouched.
            lastFailure = e
            return Result.Failed(StorageProblem.DATABASE_UNREADABLE)
        }

        // The factory names the class KSP generates, so no reflection is needed
        // and R8 cannot strip it from release builds by mistake.
        val database: ChatDatabase = Room.databaseBuilder<ChatDatabase>(
            context.applicationContext,
            files.database.absolutePath
        ) { ChatDatabase_Impl() }
            .setDriver(driver)
            .build()
        return try {
            val stored = database.metaDao().get(META_DATABASE_ID)
            when {
                stored == null && fresh -> {
                    database.metaDao().insert(StorageMetaEntity(META_DATABASE_ID, databaseId))
                    Result.Opened(database, cipherVersion)
                }

                stored != null && stored.contentEquals(databaseId) -> Result.Opened(database, cipherVersion)

                else -> {
                    database.close()
                    Result.Failed(StorageProblem.DATABASE_MISMATCH)
                }
            }
        } catch (e: SQLException) {
            lastFailure = e
            database.close()
            Result.Failed(StorageProblem.DATABASE_UNREADABLE)
        }
    }

    private fun SQLiteConnection.text(sql: String): String? = prepare(sql).use { statement ->
        if (statement.step() && !statement.isNull(0)) statement.getText(0) else null
    }

    /**
     * Our own small driver instead of SQLCipher's `SQLCipherDriver`, for two
     * settings that must hold on EVERY pooled connection, not only the first:
     * - foreign keys ON. SQLCipher re-applies its per-database configuration to
     *   each new connection, and its default is OFF; Room's own "PRAGMA
     *   foreign_keys = ON" runs once, on one connection. Setting it in the
     *   configuration makes cascading deletes reliable on all of them.
     * - `secure_delete` ON (in the key hook): deleted rows are overwritten with
     *   zeros inside the (encrypted) file. Best-effort only; see ADR 0013.
     * And one safety net: an error handler that never deletes files (SQLCipher's
     * default handler skips deletion when encryption is active, but we do not
     * rely on that).
     */
    private class CipherDriver(private val key: DatabaseKey) : SQLiteDriver {
        override fun open(fileName: String): SQLiteConnection {
            val database = SQLiteDatabase.openDatabase(
                fileName,
                key.sqlcipherKey,
                null,
                SQLiteDatabase.CREATE_IF_NECESSARY,
                KeepFilesOnCorruption,
                SecureDeleteHook
            )
            database.setForeignKeyConstraintsEnabled(true)
            return SQLCipherConnection(database)
        }

        // SQLCipher's SQLiteDatabase manages its own connection pool.
        override val hasConnectionPool: Boolean get() = true
    }

    private object SecureDeleteHook : SQLiteDatabaseHook {
        override fun preKey(connection: CipherConnection) = Unit

        override fun postKey(connection: CipherConnection) {
            // This PRAGMA returns its new value as a row, so SQLCipher requires a
            // query method; `execute` would refuse it. 1 means it took effect.
            val enabled = connection.executeForLong("PRAGMA secure_delete = ON", null, null)
            check(enabled == 1L) { "secure_delete could not be enabled" }
        }
    }

    private object KeepFilesOnCorruption : DatabaseErrorHandler {
        override fun onCorruption(dbObj: SQLiteDatabase, exception: SQLiteException) = Unit
    }
}
