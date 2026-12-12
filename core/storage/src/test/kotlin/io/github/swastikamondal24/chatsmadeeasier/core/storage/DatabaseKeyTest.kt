package io.github.swastikamondal24.chatsmadeeasier.core.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DatabaseKeyTest {
    @Test
    fun buildsSqlcipherRawKeyLiteralAndZeroesInput() {
        val raw = ByteArray(32) { (it * 8).toByte() }
        val expectedHex = raw.joinToString("") { "%02x".format(it) }
        val key = DatabaseKey.fromRaw(raw)
        assertEquals("x'$expectedHex'", String(key.sqlcipherKey, Charsets.US_ASCII))
        assertEquals(67, key.sqlcipherKey.size)
        assertTrue("input must be wiped", raw.all { it == 0.toByte() })
        assertEquals("DatabaseKey(<redacted>)", key.toString())
    }

    @Test
    fun destroyZeroesTheSharedArray() {
        val key = DatabaseKey.fromRaw(ByteArray(32) { 7 })
        val shared = key.sqlcipherKey
        key.destroy()
        assertTrue(shared.all { it == 0.toByte() })
        assertTrue(key.isDestroyed)
        try {
            key.sqlcipherKey
            fail("destroyed key must not be usable")
        } catch (_: IllegalStateException) {
            // expected
        }
    }

    @Test
    fun wrongLengthIsRejectedAndStillWiped() {
        val raw = ByteArray(16) { 1 }
        try {
            DatabaseKey.fromRaw(raw)
            fail("expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            assertTrue(raw.all { it == 0.toByte() })
        }
    }
}
