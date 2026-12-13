package io.github.swastikamondal24.chatsmadeeasier.core.storage

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fake keys only ("sk-ant-test-..."), never a real one. */
class ApiKeyVaultTest {
    private val dir = Files.createTempDirectory("vault").toFile()
    private val protector = FakeKeyProtector()
    private val vault = ApiKeyVault(dir, protector)
    private val key = "sk-ant-test-" + "a".repeat(20)

    @Test fun aSavedKeyComesBackAndIsNotStoredInTheClear() {
        assertFalse(vault.has("CLAUDE"))
        vault.save("CLAUDE", "  $key\n")
        assertTrue(vault.has("CLAUDE"))
        assertEquals(key, vault.load("CLAUDE"))
        val onDisk = dir.listFiles()!!.single().readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(onDisk.contains("sk-ant"))
    }

    @Test fun aKeyFileMovedToAnotherProviderDoesNotOpenAndIsDropped() {
        vault.save("CLAUDE", key)
        java.io.File(dir, "CLAUDE.key").copyTo(java.io.File(dir, "GEMINI.key"))
        assertNull(vault.load("GEMINI"))
        assertFalse(vault.has("GEMINI"))
        assertEquals(key, vault.load("CLAUDE"))
    }

    @Test fun aLostKeystoreKeyOrABrokenFileMeansEnterTheKeyAgain() {
        vault.save("CLAUDE", key)
        java.io.File(dir, "CLAUDE.key").writeBytes(byteArrayOf(99, 1, 2))
        assertNull(vault.load("CLAUDE"))
        vault.save("CLAUDE", key)
        protector.delete(protector.aliasPrefix + "main")
        assertNull(vault.load("CLAUDE"))
        assertFalse(vault.has("CLAUDE"))
    }

    @Test fun deleteAllRemovesEveryKeyAndTheSealingKey() {
        vault.save("CLAUDE", key)
        vault.deleteAll()
        assertFalse(vault.has("CLAUDE"))
        assertTrue(protector.aliases().isEmpty())
        assertNull(vault.load("CLAUDE"))
    }
}
