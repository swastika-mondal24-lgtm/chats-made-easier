package io.github.swastikamondal24.chatsmadeeasier.core.storage

import io.github.swastikamondal24.chatsmadeeasier.core.storage.OverlapMatcher.Plan
import io.github.swastikamondal24.chatsmadeeasier.core.storage.OverlapMatcher.Reason
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Letters stand for message digests: "ABCDE" is five messages. Repeated
 * letters are identical messages (the same "Yes" sent twice).
 */
class OverlapMatcherTest {
    private fun seq(s: String): List<ByteArray> = s.map { byteArrayOf(it.code.toByte()) }

    private fun plan(stored: String, incoming: String): Plan = OverlapMatcher.plan(seq(stored), seq(incoming))

    @Test
    fun `a longer export of the same chat appends only the new messages`() {
        assertEquals(Plan.Append(5, 5), plan("ABCDE", "ABCDEFG"))
    }

    @Test
    fun `an export that starts later still lines up`() {
        assertEquals(Plan.Append(3, 3), plan("ABCDE", "CDEFG"))
    }

    @Test
    fun `the same or an older export adds nothing`() {
        assertEquals(Plan.NothingNew(5), plan("ABCDE", "ABCDE"))
        assertEquals(Plan.NothingNew(2), plan("ABCDE", "AB"))
        assertEquals(Plan.NothingNew(3), plan("ABCDE", "BCD"))
    }

    @Test
    fun `identical repeated messages are kept, not merged`() {
        // Stored ends "Yes Yes"; the export adds a third "Yes".
        assertEquals(Plan.Append(5, 5), plan("ABCYY", "ABCYYY"))
    }

    @Test
    fun `an unrelated export asks the person`() {
        assertEquals(Plan.Uncertain(Reason.NO_OVERLAP), plan("ABCDE", "VWXYZ"))
    }

    @Test
    fun `a one or two message overlap is not trusted`() {
        assertEquals(Plan.Uncertain(Reason.SHORT_OVERLAP), plan("ABCDE", "DEFG"))
    }

    @Test
    fun `an export with different earlier messages asks the person`() {
        assertEquals(Plan.Uncertain(Reason.EARLIER_MESSAGES_DIFFER), plan("ABCDE", "XABCDEF"))
        assertEquals(Plan.Uncertain(Reason.EARLIER_MESSAGES_DIFFER), plan("ABCDE", "XBCDEF"))
    }

    @Test
    fun `two equally good alignments are ambiguous`() {
        assertEquals(Plan.Uncertain(Reason.AMBIGUOUS), plan("YYY", "YYYY"))
    }

    @Test
    fun `a chat of thousands of identical messages is refused quickly`() {
        assertEquals(Plan.Uncertain(Reason.TOO_REPETITIVE), plan("YYY", "Y".repeat(2_001)))
    }

    @Test
    fun `empty sides`() {
        assertEquals(Plan.Append(0, 0), plan("", "AB"))
        assertEquals(Plan.NothingNew(0), plan("AB", ""))
    }

    @Test
    fun `a stored chat shorter than the minimum overlap can still be extended`() {
        assertEquals(Plan.Append(2, 2), plan("AB", "ABC"))
    }
}
