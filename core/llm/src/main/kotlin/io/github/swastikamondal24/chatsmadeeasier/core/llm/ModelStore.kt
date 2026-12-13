package io.github.swastikamondal24.chatsmadeeasier.core.llm

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** What [ModelStore.install] did. */
sealed interface InstallResult {
    data class Installed(val spec: ModelSpec) : InstallResult

    /**
     * The file is not one of [KnownModels]. [sha256] is null when it was refused
     * by size before copying. The screen shows the hash so the person can compare
     * it with the one on the download page.
     */
    data class Unknown(val size: Long?, val sha256: String?) : InstallResult

    /** Not enough free space for the copy (with a margin). */
    data class NoSpace(val needed: Long, val free: Long) : InstallResult

    data object Cancelled : InstallResult

    /** Reading or writing failed. Nothing is left behind. */
    data object Failed : InstallResult
}

/**
 * Keeps at most one model file in an app-private folder (step 12, ADR 0018).
 *
 * Installing copies the picked file and computes its SHA-256 in the same pass
 * (like Python's `hashlib.sha256()` fed chunk by chunk while writing), into a
 * temporary `.part` file. Only a file whose size and hash match a pinned model
 * is renamed into place, together with a small marker naming the model. Any
 * other outcome deletes the partial copy: a refused, cancelled or failed
 * install leaves nothing behind.
 *
 * Plain java.io, no Android: tested on the JVM.
 */
class ModelStore(
    private val dir: File,
    /** The accepted models; tests pass small made-up ones. */
    private val models: List<ModelSpec> = KnownModels.ALL,
    /**
     * Bytes the app may still write. No default on purpose: on Android the
     * right answer is StorageManager.getAllocatableBytes (it counts cache the
     * system can clear), which needs a Context, so the app passes it in.
     */
    private val freeSpace: () -> Long
) {
    private val maxSize = models.maxOf { it.sizeBytes }

    private val part get() = File(dir, "incoming.part")
    private val marker get() = File(dir, "installed.txt")

    /** The installed model, if its file is still there with the right size. */
    fun installed(): ModelSpec? {
        val spec =
            marker.takeIf { it.isFile }?.readText()?.trim()?.let { id -> models.firstOrNull { it.id == id } }
                ?: return null
        val file = fileOf(spec)
        return spec.takeIf { file.isFile && file.length() == spec.sizeBytes }
    }

    fun fileOf(spec: ModelSpec): File = File(dir, spec.id + ".litertlm")

    /** Removes a copy left by an install that the app did not finish (process killed). */
    fun cleanUp() {
        part.delete()
    }

    /**
     * @param expectedSize the size the file picker reported, if any: an unknown
     *   size is refused before copying anything.
     * @param onProgress bytes copied so far, about every 8 MB.
     */
    fun install(
        input: () -> InputStream,
        expectedSize: Long?,
        onProgress: (Long) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): InstallResult {
        if (expectedSize != null && models.none { it.sizeBytes == expectedSize }) {
            return InstallResult.Unknown(expectedSize, null)
        }
        val needed = (expectedSize ?: maxSize) + SPACE_MARGIN
        val free = freeSpace()
        if (free < needed) return InstallResult.NoSpace(needed, free)
        if (!dir.isDirectory && !dir.mkdirs()) return InstallResult.Failed

        val digest = MessageDigest.getInstance("SHA-256")
        var copied = 0L
        val outcome = try {
            input().use { from ->
                part.outputStream().use { to ->
                    val buffer = ByteArray(BUFFER)
                    var nextReport = REPORT_EVERY
                    while (true) {
                        if (isCancelled()) return@use InstallResult.Cancelled
                        val n = from.read(buffer)
                        if (n < 0) break
                        to.write(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        copied += n
                        // Larger than every known model: stop, do not fill the disk.
                        if (copied > maxSize) return@use InstallResult.Unknown(copied, null)
                        if (copied >= nextReport) {
                            onProgress(copied)
                            nextReport += REPORT_EVERY
                        }
                    }
                    null
                }
            }
        } catch (_: IOException) {
            InstallResult.Failed
        } catch (_: SecurityException) {
            InstallResult.Failed
        }
        if (outcome != null) {
            part.delete()
            return outcome
        }

        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        val spec = models.firstOrNull { it.sizeBytes == copied && it.sha256 == hash }
        if (spec == null) {
            part.delete()
            return InstallResult.Unknown(copied, hash)
        }
        // One model at a time: they are several GB each.
        models.forEach { fileOf(it).delete() }
        if (!part.renameTo(fileOf(spec))) {
            part.delete()
            return InstallResult.Failed
        }
        marker.writeText(spec.id)
        return InstallResult.Installed(spec)
    }

    /** Deletes the model and its marker. True when nothing is left. */
    fun delete(): Boolean {
        marker.delete()
        part.delete()
        models.forEach { fileOf(it).delete() }
        return models.none { fileOf(it).exists() } && !marker.exists()
    }

    companion object {
        private const val BUFFER = 1 shl 20
        private const val REPORT_EVERY = 8L shl 20

        /** Free space to keep beyond the copy, so the phone does not run full. */
        const val SPACE_MARGIN = 512L shl 20
    }
}
