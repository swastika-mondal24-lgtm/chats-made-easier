package io.github.swastikamondal24.chatsmadeeasier.model

import android.content.Context
import android.os.StatFs
import android.os.storage.StorageManager
import android.util.Log
import io.github.swastikamondal24.chatsmadeeasier.core.llm.InstallResult
import io.github.swastikamondal24.chatsmadeeasier.core.llm.LiteRtRuntime
import io.github.swastikamondal24.chatsmadeeasier.core.llm.LocalModel
import io.github.swastikamondal24.chatsmadeeasier.core.llm.ModelLoadException
import io.github.swastikamondal24.chatsmadeeasier.core.llm.ModelRuntime
import io.github.swastikamondal24.chatsmadeeasier.core.llm.ModelSpec
import io.github.swastikamondal24.chatsmadeeasier.core.llm.ModelStore
import io.github.swastikamondal24.chatsmadeeasier.core.llm.describe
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
    private val runtime: ModelRuntime = LiteRtRuntime(File(context.cacheDir, "litertlm")),
    /** Used when the GPU loads but fails while answering (a driver problem): same model on the CPU. */
    private val cpuRuntime: ModelRuntime = LiteRtRuntime(File(context.cacheDir, "litertlm"), useGpu = false)
) : ModelManager {
    @Volatile
    override var lastError: String? = null
        private set

    private fun failed(stage: String, error: Throwable) {
        lastError = "$stage: ${describe(error)}"
        // Logcat tag for debugging on the phone (adb logcat -s ChatsMadeEasier).
        // Load and speed-check errors never contain chat text (the prompt is synthetic).
        Log.e(TAG, "model $stage failed", error)
    }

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
        lastError = null
        val file = store.fileOf(spec)
        val first = runCatching { timed(spec) { runtime.load(file) } }
        first.getOrNull()?.let { return@withContext it }
        val error = first.exceptionOrNull() ?: return@withContext null
        failed("speed check", error)
        // Nothing could load at all: a CPU retry would fail the same way.
        if (error is ModelLoadException) return@withContext null
        // The GPU may load and then fail while answering (a driver problem): try the CPU once.
        val cpu = runCatching { timed(spec) { cpuRuntime.load(file) } }
        cpu.exceptionOrNull()?.let { failed("speed check on CPU", it) }
        cpu.getOrNull()
    }

    /** Loads with [load], answers the fixed prompt, closes the model, and times each part. */
    private suspend fun timed(spec: ModelSpec, load: () -> LocalModel): SpeedResult {
        val start = System.nanoTime()
        return load().use { model ->
            val ready = System.nanoTime()
            var first = 0L
            var pieces = 0
            val reply = StringBuilder()
            model.generate(ModelManager.SPEED_PROMPT).collect { piece ->
                if (pieces == 0) first = System.nanoTime()
                pieces++
                reply.append(piece)
            }
            check(pieces > 0) { "the model returned no text" }
            val end = System.nanoTime()
            SpeedResult(
                model = spec.displayName,
                backend = model.backend,
                loadMs = (ready - start) / 1_000_000,
                firstPieceMs = (first - ready).coerceAtLeast(0) / 1_000_000,
                pieces = pieces,
                generateMs = (end - ready) / 1_000_000,
                reply = reply.toString()
            )
        }
    }

    override suspend fun load(): LocalModel? = withContext(Dispatchers.Default) {
        val spec = store.installed() ?: return@withContext null
        // A failed load (old GPU driver, file damaged after install) is reported as "could not load".
        lastError = null
        runCatching { runtime.load(store.fileOf(spec)) }.onFailure { failed("load", it) }.getOrNull()
    }

    private companion object {
        const val TAG = "ChatsMadeEasier"
    }
}
