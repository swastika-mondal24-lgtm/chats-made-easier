package io.github.swastikamondal24.chatsmadeeasier.model

import android.content.Context
import android.os.StatFs
import android.os.storage.StorageManager
import io.github.swastikamondal24.chatsmadeeasier.core.llm.InstallResult
import io.github.swastikamondal24.chatsmadeeasier.core.llm.LiteRtRuntime
import io.github.swastikamondal24.chatsmadeeasier.core.llm.LocalModel
import io.github.swastikamondal24.chatsmadeeasier.core.llm.ModelRuntime
import io.github.swastikamondal24.chatsmadeeasier.core.llm.ModelSpec
import io.github.swastikamondal24.chatsmadeeasier.core.llm.ModelStore
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The real [ModelManager]: the model file lives in the app's private files
 * folder (not backed up: allowBackup is false and the extraction rules exclude
 * everything), and LiteRT-LM runs it.
 */
class AppModelManager(
    context: Context,
    private val runtime: ModelRuntime = LiteRtRuntime(File(context.cacheDir, "litertlm"))
) : ModelManager {
    private val modelDir = File(context.filesDir, "models")
    private val storage = context.getSystemService(StorageManager::class.java)
    private val store = ModelStore(modelDir, freeSpace = ::allocatableBytes)

    /**
     * Space the app may use, counting cached files Android would clear for us
     * (lint UsableSpace). Falls back to the plain free space if the storage
     * service cannot answer (StatFs: the file system's own count).
     */
    private fun allocatableBytes(): Long = runCatching {
        modelDir.mkdirs()
        storage.getAllocatableBytes(storage.getUuidForPath(modelDir))
    }.getOrElse { StatFs(modelDir.path).availableBytes }

    override val available = true

    override suspend fun installed(): ModelSpec? = withContext(Dispatchers.IO) {
        store.cleanUp()
        store.installed()
    }

    override suspend fun install(
        file: ModelFile,
        onProgress: (Long) -> Unit,
        isCancelled: () -> Boolean
    ): InstallResult = withContext(Dispatchers.IO) {
        store.install(file.open, file.size, onProgress, isCancelled)
    }

    override suspend fun delete(): Boolean = withContext(Dispatchers.IO) { store.delete() }

    override suspend fun speedCheck(): SpeedResult? = withContext(Dispatchers.Default) {
        val spec = store.installed() ?: return@withContext null
        runCatching {
            val start = System.nanoTime()
            runtime.load(store.fileOf(spec)).use { model ->
                val loaded = System.nanoTime()
                var first = 0L
                var pieces = 0
                val reply = StringBuilder()
                model.generate(ModelManager.SPEED_PROMPT).collect { piece ->
                    if (pieces == 0) first = System.nanoTime()
                    pieces++
                    reply.append(piece)
                }
                val end = System.nanoTime()
                SpeedResult(
                    model = spec.displayName,
                    backend = model.backend,
                    loadMs = (loaded - start) / 1_000_000,
                    firstPieceMs = (first - loaded).coerceAtLeast(0) / 1_000_000,
                    pieces = pieces,
                    generateMs = (end - loaded) / 1_000_000,
                    reply = reply.toString()
                )
            }
        }.getOrNull()
    }

    override suspend fun load(): LocalModel? = withContext(Dispatchers.Default) {
        val spec = store.installed() ?: return@withContext null
        // A failed load (old GPU driver, file damaged after install) is reported as "could not load".
        runCatching { runtime.load(store.fileOf(spec)) }.getOrNull()
    }
}
