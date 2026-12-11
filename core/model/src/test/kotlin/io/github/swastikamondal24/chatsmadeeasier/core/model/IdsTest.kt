package io.github.swastikamondal24.chatsmadeeasier.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class IdsTest {
    @Test
    fun aliasAcceptsWellFormedValues() {
        for (value in listOf("PERSON_1", "PHONE_12", "URL_999999")) {
            assertEquals(value, Alias(value).value)
        }
    }

    @Test
    fun aliasRejectsMalformedValues() {
        val bad =
            listOf("person_1", "PERSON_0", "PERSON_01", "PERSON-1", "PERSON_", "_1", "PERSON_1 ", "PERSON_1000000", "")
        for (value in bad) {
            assertThrows("expected rejection of '$value'", IllegalArgumentException::class.java) { Alias(value) }
        }
    }

    @Test
    fun aliasExposesCategoryAndNumber() {
        val alias = Alias.of("PERSON", 3)
        assertEquals("PERSON_3", alias.value)
        assertEquals("PERSON", alias.category)
        assertEquals(3, alias.number)
    }

    @Test
    fun valueClassesCompareByValue() {
        assertEquals(Alias("PERSON_2"), Alias("PERSON_2"))
        assertNotEquals(Alias("PERSON_2"), Alias("PERSON_3"))
    }

    @Test
    fun idsRequireCanonicalLowerCaseUuids() {
        val canonical = "3f2a9c1e-5b7d-4e8a-9c21-7d4e5f6a8b90"
        assertEquals(canonical, ChatId(canonical).value)
        assertThrows(IllegalArgumentException::class.java) { ChatId(canonical.uppercase()) }
        assertThrows(IllegalArgumentException::class.java) { MessageId("not-a-uuid") }
        // UUID.fromString accepts this short form, but it is not canonical.
        assertThrows(IllegalArgumentException::class.java) { MessageId("1-2-3-4-5") }
    }

    @Test
    fun randomIdsAreValidAndDistinct() {
        assertNotEquals(ChatId.random(), ChatId.random())
        assertNotEquals(MessageId.random(), MessageId.random())
    }

    @Test
    fun fingerprintRequires64LowerCaseHexCharacters() {
        val hex = "a".repeat(64)
        assertEquals(hex, Fingerprint(hex).hex)
        assertThrows(IllegalArgumentException::class.java) { Fingerprint("A".repeat(64)) }
        assertThrows(IllegalArgumentException::class.java) { Fingerprint("a".repeat(63)) }
        assertThrows(IllegalArgumentException::class.java) { Fingerprint("g".repeat(64)) }
    }
}
