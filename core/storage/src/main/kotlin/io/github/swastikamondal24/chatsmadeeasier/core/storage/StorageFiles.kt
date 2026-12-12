package io.github.swastikamondal24.chatsmadeeasier.core.storage

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Where saved storage lives on disk, and the few file operations the key
 * lifecycle needs. Everything sits in one directory; on Android that is
 * `noBackupFilesDir/saved-chats`, which is app-private, encrypted by the
 * phone's file-based encryption, and never included in backups.
 *
 * Files:
 * - `chats.db` plus SQLite's sidecars (`-journal`, `-wal`, `-shm`): the database, encrypted by SQLCipher.
 * - `dek.envelope`: the wrapped database key ([KeyEnvelope]).
 * - `reset.marker`: present only while "delete all saved data" is running, so
 *   an interrupted reset is finished before anything else opens storage.
 *   It contains no data.
 *
 * `open` so tests can inject failures (a crash halfway through a reset).
 */
open class StorageFiles(val directory: File) {
    val database: File get() = File(directory, DATABASE_NAME)
    val envelope: File get() = File(directory, "dek.envelope")
    private val envelopeTemp: File get() = File(directory, "dek.envelope.tmp")
    val resetMarker: File get() = File(directory, "reset.marker")

    /**
     * The database and its sidecar files. ".lck" is the lock file Room 3's
     * driver creates beside the database (found by the step 10 speed test: it
     * survived "delete all"). It holds no chat data, but a complete delete
     * leaves nothing behind.
     */
    fun databaseFiles(): List<File> =
        listOf("", "-journal", "-wal", "-shm", ".lck").map { File(directory, DATABASE_NAME + it) }

    open fun databaseExists(): Boolean = database.exists()

    /** The envelope's bytes, or null if there is none. Oversized files are read only up to a bound. */
    @Throws(IOException::class)
    open fun readEnvelope(): ByteArray? {
        val file = envelope
        if (!file.exists()) return null
        file.inputStream().use { input ->
            // One byte more than allowed, so KeyEnvelope.decode sees "too large".
            val buffer = ByteArray(KeyEnvelope.MAX_ENCODED_BYTES + 1)
            var n = 0
            while (n < buffer.size) {
                val r = input.read(buffer, n, buffer.size - n)
                if (r < 0) break
                n += r
            }
            return buffer.copyOf(n)
        }
    }

    /**
     * Writes the envelope so a crash leaves either the old file or the new one,
     * never half of one: write a temporary file, force it to storage, then
     * rename it over the real name (a rename within one directory is atomic).
     */
    @Throws(IOException::class)
    open fun writeEnvelopeAtomically(bytes: ByteArray) {
        ensureDirectory()
        val temp = envelopeTemp
        FileOutputStream(temp).use { out ->
            out.write(bytes)
            out.fd.sync()
        }
        if (!temp.renameTo(envelope)) {
            temp.delete()
            throw IOException("could not move envelope into place")
        }
    }

    /** Removes a temporary envelope left by a crash during [writeEnvelopeAtomically]. */
    open fun removeTemporaryFiles() {
        envelopeTemp.delete()
    }

    open fun deleteEnvelope(): Boolean = !envelope.exists() || envelope.delete()

    /** Deletes the database and every sidecar. True if none is left. */
    open fun deleteDatabaseFiles(): Boolean = databaseFiles().all { !it.exists() || it.delete() }

    open fun hasResetMarker(): Boolean = resetMarker.exists()

    @Throws(IOException::class)
    open fun writeResetMarker() {
        ensureDirectory()
        FileOutputStream(resetMarker).use { out ->
            out.write(RESET_MARKER_CONTENT)
            out.fd.sync()
        }
    }

    open fun clearResetMarker(): Boolean = !resetMarker.exists() || resetMarker.delete()

    /** Names of storage files still present; empty after a complete reset. */
    fun leftovers(): List<String> = (databaseFiles() + envelope + envelopeTemp).filter { it.exists() }.map { it.name }

    @Throws(IOException::class)
    private fun ensureDirectory() {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("could not create storage directory")
    }

    companion object {
        const val DATABASE_NAME = "chats.db"
        private val RESET_MARKER_CONTENT = "reset in progress\n".toByteArray(Charsets.US_ASCII)
    }
}
