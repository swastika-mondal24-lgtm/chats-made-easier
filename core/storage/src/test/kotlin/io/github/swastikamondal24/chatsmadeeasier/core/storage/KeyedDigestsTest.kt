package io.github.swastikamondal24.chatsmadeeasier.core.storage

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class KeyedDigestsTest {
    private val secretA = ByteArray(32) { it.toByte() }
    private val secretB = ByteArray(32) { (it + 1).toByte() }

    private fun KeyedDigests.yes(alias: String? = "PERSON_1", text: String = "Yes") =
        message("2024-03-01T10:30", "MINUTE", "TEXT", alias, text)

    @Test
    fun `same message and secret give the same digest`() {
        assertArrayEquals(KeyedDigests(secretA).yes(), KeyedDigests(secretA).yes())
    }

    @Test
    fun `another chat's secret gives an unrelated digest`() {
        assertFalse(KeyedDigests(secretA).yes().contentEquals(KeyedDigests(secretB).yes()))
    }

    @Test
    fun `fields are length-prefixed so shifted text does not collide`() {
        val d = KeyedDigests(secretA)
        assertFalse(d.yes("PERSON_1", "Yes").contentEquals(d.yes("PERSON_1Y", "es")))
        assertFalse(d.yes(null, "x").contentEquals(d.yes("PERSON_1", "x")))
    }

    @Test
    fun `message and source digests are domain separated`() {
        val d = KeyedDigests(secretA)
        assertEquals(32, d.source(ByteArray(32)).size)
        assertFalse(d.source(ByteArray(32)).contentEquals(d.yes()))
    }

    @Test
    fun `hex round trip and secret size`() {
        val bytes = byteArrayOf(0, 15, -1, 16)
        assertEquals("000fff10", KeyedDigests.hex(bytes))
        assertArrayEquals(bytes, KeyedDigests.unhex("000fff10"))
        assertThrows(IllegalArgumentException::class.java) { KeyedDigests(ByteArray(16)) }
    }
}
