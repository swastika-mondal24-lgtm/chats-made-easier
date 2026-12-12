package io.github.swastikamondal24.chatsmadeeasier.core.storage

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class KeyEnvelopeTest {
    private val id = ByteArray(16) { it.toByte() }
    private val alias = KeyProtector.ALIAS_PREFIX + "0011223344556677"
    private val iv = ByteArray(12) { (40 + it).toByte() }
    private val ct = ByteArray(48) { (100 + it).toByte() }

    private fun envelope() = KeyEnvelope(id, alias, iv, ct)

    private fun assertMalformed(bytes: ByteArray) {
        try {
            KeyEnvelope.decode(bytes)
            fail("expected MalformedException")
        } catch (_: KeyEnvelope.MalformedException) {
            // expected
        }
    }

    @Test
    fun roundTripKeepsEveryField() {
        val decoded = KeyEnvelope.decode(envelope().encode())
        assertArrayEquals(id, decoded.databaseId)
        assertEquals(alias, decoded.kekAlias)
        assertArrayEquals(iv, decoded.iv)
        assertArrayEquals(ct, decoded.ciphertext)
        assertArrayEquals(envelope().aad(), decoded.aad())
    }

    @Test
    fun everyTruncationIsRejected() {
        val bytes = envelope().encode()
        for (n in 0 until bytes.size) assertMalformed(bytes.copyOf(n))
    }

    @Test
    fun trailingBytesOversizeAndWrongVersionAreRejected() {
        val bytes = envelope().encode()
        assertMalformed(bytes + byteArrayOf(0))
        assertMalformed(ByteArray(KeyEnvelope.MAX_ENCODED_BYTES + 1))
        assertMalformed(bytes.copyOf().also { it[4] = 2 })
        assertMalformed(bytes.copyOf().also { it[0] = 'X'.code.toByte() })
    }

    @Test
    fun aliasWithForbiddenCharactersIsRejected() {
        val bytes = envelope().encode()
        val aliasStart = 4 + 1 + 16 + 1
        assertMalformed(bytes.copyOf().also { it[aliasStart] = ' '.code.toByte() })
        assertFalse(KeyEnvelope.isValidAlias(""))
        assertFalse(KeyEnvelope.isValidAlias("a".repeat(65)))
        assertTrue(KeyEnvelope.isValidAlias(alias))
    }

    @Test
    fun aadBindsDatabaseIdAndAlias() {
        val other = KeyEnvelope.aadFor(ByteArray(16), alias)
        assertFalse(other.contentEquals(envelope().aad()))
        val otherAlias = KeyEnvelope.aadFor(id, KeyProtector.ALIAS_PREFIX + "ffffffffffffffff")
        assertFalse(otherAlias.contentEquals(envelope().aad()))
    }

    @Test
    fun gettersReturnCopies() {
        val e = envelope()
        e.databaseId[0] = 99
        e.iv[0] = 99
        assertArrayEquals(id, e.databaseId)
        assertArrayEquals(iv, e.iv)
        assertEquals("KeyEnvelope(v1, alias=$alias)", e.toString())
    }
}
