package io.github.swastikamondal24.chatsmadeeasier.core.ingestion

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Step 8b: aliases stay stable across re-imports through keyed digests, and verified results carry what the store needs. */
class ContinuityTest {
    private val pipeline = ImportPipeline()
    private val secret = ByteArray(32) { (it * 3).toByte() }

    private fun ready(text: String, continuation: AliasContinuation?): VerifiedConversation {
        val r = pipeline.run(TestSupport.text(text), ImportOptions(continuation = continuation))
        assertTrue("$r", r is ImportResult.Ready)
        return (r as ImportResult.Ready).conversation
    }

    private fun known(c: VerifiedConversation): Map<String, Alias> = c.aliasDigests.associate {
        it.digestHex to it.alias
    }

    @Test fun `without a continuation no digests are produced`() {
        val c = ready(TestSupport.simpleChat(), null)
        assertTrue(c.aliasDigests.isEmpty())
    }

    @Test fun `a re-import with swapped first speaker keeps each person's alias`() {
        val first =
            ready(TestSupport.simpleChat(a = "Asha Rao", b = "Ravi Kumar"), AliasContinuation(secret, emptyMap()))
        val firstAliasOfAsha = first.messages.first().senderAlias
        // In the new export Ravi speaks first, so a fresh import would call him PERSON_1.
        val again = ready(
            TestSupport.simpleChat(a = "Ravi Kumar", b = "Asha Rao"),
            AliasContinuation(secret, known(first))
        )
        val ravi = again.messages.first().senderAlias
        assertNotEquals(firstAliasOfAsha, ravi)
        assertEquals(first.messages[1].senderAlias, ravi)
        assertEquals(firstAliasOfAsha, again.messages[1].senderAlias)
    }

    @Test fun `a newcomer gets the next free number, not a reused one`() {
        val first =
            ready(TestSupport.simpleChat(a = "Asha Rao", b = "Ravi Kumar"), AliasContinuation(secret, emptyMap()))
        val again = ready(
            TestSupport.simpleChat(a = "Meena Das", b = "Asha Rao"),
            AliasContinuation(secret, known(first))
        )
        val meena = again.messages.first().senderAlias!!
        val used = first.aliasDigests.map { it.alias }.filter { it.category == "PERSON" }
        assertFalse(meena in used)
        assertEquals(used.maxOf { it.number } + 1, meena.number)
    }

    @Test fun `digests depend on the chat secret`() {
        val a = ready(TestSupport.simpleChat(), AliasContinuation(secret, emptyMap()))
        val b = ready(TestSupport.simpleChat(), AliasContinuation(ByteArray(32) { 1 }, emptyMap()))
        assertEquals(a.aliasDigests.size, b.aliasDigests.size)
        assertTrue(
            a.aliasDigests.map {
                it.digestHex
            }.toSet().intersect(b.aliasDigests.map { it.digestHex }.toSet()).isEmpty()
        )
        // With the other chat's secret, nothing is recognised, so aliases start from 1 again.
        assertTrue(b.aliasDigests.all { it.digestHex.length == 64 })
    }

    @Test fun `verified conversation carries hash, versions and an immutable copy`() {
        val text = TestSupport.simpleChat()
        val c = ready(text, null)
        val expected = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        assertArrayEquals(expected, c.transcriptSha256)
        assertEquals(ToolVersions(1, 1, 1), c.versions)
        try {
            @Suppress("UNCHECKED_CAST")
            (c.messages as MutableList<Any>).clear()
            throw AssertionError("messages list must not be mutable")
        } catch (_: UnsupportedOperationException) {
            // expected
        }
        assertFalse(c.toString().contains("Asha"))
        assertEquals("AliasContinuation(<0 known>)", AliasContinuation(secret, emptyMap()).toString())
    }

    @Test fun `invalid continuation inputs are refused`() {
        try {
            AliasContinuation(ByteArray(16), emptyMap())
            throw AssertionError("short secret accepted")
        } catch (_: IllegalArgumentException) {
            // expected
        }
        try {
            AliasContinuation(secret, mapOf("not-hex" to Alias("PERSON_1")))
            throw AssertionError("bad digest accepted")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }
}
