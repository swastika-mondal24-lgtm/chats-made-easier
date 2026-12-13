package io.github.swastikamondal24.chatsmadeeasier.core.llm

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Step 12: installing a model file checks size and SHA-256 and leaves nothing behind otherwise. */
class ModelStoreTest {
    private val good = ByteArray(300_000) { (it % 251).toByte() }
    private val other = ByteArray(200_000) { (it % 13).toByte() }
    private fun sha(b: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private val small = ModelSpec("small", "Small", "small.litertlm", good.size.toLong(), sha(good), "test", "test")
    private val big = ModelSpec("big", "Big", "big.litertlm", other.size.toLong(), sha(other), "test", "test")
    private val dir: File = Files.createTempDirectory("models").toFile()
    private fun store(free: Long = Long.MAX_VALUE) = ModelStore(dir, listOf(small, big)) { free }

    private fun leftovers() = dir.listFiles().orEmpty().map { it.name }.sorted()

    @Test fun aPinnedFileIsInstalledAndReplacesTheOtherModel() {
        val s = store()
        assertEquals(InstallResult.Installed(big), s.install({ ByteArrayInputStream(other) }, other.size.toLong()))
        assertEquals(big, s.installed())
        var progress = 0L
        assertEquals(InstallResult.Installed(small), s.install({ ByteArrayInputStream(good) }, null, { progress = it }))
        assertEquals(small, s.installed())
        assertEquals(listOf("installed.txt", "small.litertlm"), leftovers())
        assertTrue(s.delete())
        assertNull(s.installed())
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun anUnknownSizeIsRefusedBeforeCopying() {
        var opened = false
        val r = store().install({
            opened = true
            ByteArrayInputStream(good)
        }, 123L)
        assertEquals(InstallResult.Unknown(123L, null), r)
        assertFalse(opened)
    }

    @Test fun aChangedByteIsRefusedWithItsHashAndNothingIsKept() {
        val tampered = good.copyOf().also { it[1000] = 7 }
        val r = store().install({ ByteArrayInputStream(tampered) }, tampered.size.toLong())
        assertEquals(InstallResult.Unknown(tampered.size.toLong(), sha(tampered)), r)
        assertEquals(emptyList<String>(), leftovers())
        assertNull(store().installed())
    }

    @Test fun tooLittleSpaceCancelAndErrorsLeaveNothing() {
        assertTrue(
            store(free = 1000).install({
                ByteArrayInputStream(good)
            }, good.size.toLong()) is InstallResult.NoSpace
        )
        assertEquals(
            InstallResult.Cancelled,
            store().install({
                ByteArrayInputStream(good)
            }, null, isCancelled = { true })
        )
        val failing = object : InputStream() {
            var n = 0
            override fun read(): Int = if (n++ < 10) 1 else throw IOException()
            override fun read(b: ByteArray, off: Int, len: Int): Int = if (n++ <
                2
            ) {
                len.coerceAtMost(10)
            } else {
                throw IOException()
            }
        }
        assertEquals(InstallResult.Failed, store().install({ failing }, null))
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun aFileLargerThanEveryModelStopsEarly() {
        val huge = ByteArray(400_000)
        val r = store().install({ ByteArrayInputStream(huge) }, null)
        assertTrue(r is InstallResult.Unknown && r.sha256 == null)
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test fun pinnedModelsAreGemma4WithFullHashes() {
        assertEquals(listOf("gemma-4-e2b", "gemma-4-e4b"), KnownModels.ALL.map { it.id })
        KnownModels.ALL.forEach { assertTrue(it.sha256.matches(Regex("[0-9a-f]{64}"))) }
    }
}
