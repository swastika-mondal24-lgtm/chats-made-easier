package io.github.swastikamondal24.chatsmadeeasier.core.privacy

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The concrete cases raised in the privacy review, each as a test. */
class ReviewExamplesTest {
    private val random = Random(1)
    private val mobile = Synthetic.mobile(random)

    @Test
    fun overlappingUpiAndNameBecomeOneUpiAlias() {
        val s = session("Rahul")
        assertEquals("Send payment to UPI_1.", s.mask("Send payment to rahul123@" + "upi."))
    }

    @Test
    fun fiveSpellingsOfOneNumberShareOneAlias() {
        val s = session("Asha")
        val spellings = listOf(
            "+91 " + Synthetic.grouped(mobile, 5),
            mobile,
            "+91-" + Synthetic.grouped(mobile, 5, separator = "-"),
            "(+91) " + Synthetic.grouped(mobile, 5),
            Synthetic.inScript(mobile, '\u09E6')
        )
        for (spelling in spellings) assertEquals(spelling, "call PHONE_1", s.mask("call $spelling"))
    }

    @Test
    fun bengaliDigitsAreDetectedAndTheRestOfTheTextIsUntouched() {
        val bengaliText = "\u0986\u09AE\u09BE\u09B0 \u09A8\u09AE\u09CD\u09AC\u09B0 "
        val result = session().mask(bengaliText + Synthetic.inScript(mobile, '\u09E6'))
        assertEquals(bengaliText + "PHONE_1", result)
    }

    @Test
    fun hiddenCharactersInsideANumberDoNotHideIt() {
        val sneaky = mobile.substring(0, 3) + "\u200B" + mobile.substring(3, 7) + "\u2060" + mobile.substring(7)
        assertEquals("ping PHONE_1 now", session().mask("ping $sneaky now"))
    }

    @Test
    fun sensitiveDatesAreMaskedOrdinaryDatesAndAmountsKept() {
        val text = "My DOB is 15/06/2004. My card expires on 12/29. The workshop is on 20/12/2026 and costs \u20B9500."
        val expected = "My DOB is DOB_1. My card expires on EXPIRY_1. " +
            "The workshop is on 20/12/2026 and costs \u20B9500."
        assertEquals(expected, session().mask(text))
    }

    @Test
    fun checksumIsAConfidenceSignalNotAGate() {
        val s = session()
        assertEquals("id AADHAAR_1", s.mask("id " + Synthetic.grouped(Synthetic.aadhaar(random), 4, 4)))
        // Bad checksum but "Aadhaar" nearby: still masked as Aadhaar.
        assertEquals("my aadhaar AADHAAR_2", s.mask("my aadhaar " + Synthetic.aadhaarBadChecksum(random)))
        // Bad checksum, no context: still masked, by the long-number fallback.
        assertEquals("ref NUMBER_1", s.mask("ref " + Synthetic.aadhaarBadChecksum(random)))
    }

    @Test
    fun partlyHiddenCardIsMaskedWhenCardIsMentioned() {
        assertEquals("My card number is CARD_1.", session().mask("My card number is XXXX XXXX XXXX 4821."))
        assertEquals("Order XXXX XXXX XXXX 4821 shipped", session().mask("Order XXXX XXXX XXXX 4821 shipped"))
    }

    @Test
    fun existingPlaceholderTextIsEscapedAndMaskingIsIdempotent() {
        val s = session("Rahul")
        val once = s.mask("Our test account is called PERSON_1. Rahul set it up.")
        assertEquals("Our test account is called PERSON-1. PERSON_1 set it up.", once)
        assertEquals(once, s.mask(once))
    }

    @Test
    fun nameOrWordDependsOnCapitalisation() {
        val s = session("Rose Fernandes")
        assertEquals("PERSON_1 bought a rose.", s.mask("Rose bought a rose."))
    }

    @Test
    fun monthNamesThatAreParticipantsAreMaskedConservatively() {
        // Privacy first: a participant called May is masked even when "May" is the month.
        val r = session("May Thomas").maskText("May will visit in May.")
        assertEquals("PERSON_1 will visit in PERSON_1.", r.text)
        assertTrue(r.spans.all { it.confidence < 0.7 })
    }

    @Test
    fun knownSurnameWithHonorificIsMasked() {
        assertEquals("Ask PERSON_1 ji about it.", session("Rahul Sharma").mask("Ask Sharma ji about it."))
    }

    @Test
    fun unknownReferencesAreNotClaimedToBeFound() {
        // Documented limit: no participant called R, and "my professor" is indirect.
        val text = "Tell R to call me. My professor has approved it."
        assertEquals(text, session("Asha").mask(text))
    }

    @Test
    fun indicNameKeepsItsGrammaticalSuffix() {
        val rahul = "\u09B0\u09BE\u09B9\u09C1\u09B2"
        val s = session(rahul)
        assertEquals("PERSON_1\u09C7\u09B0 \u09AC\u0987", s.mask(rahul + "\u09C7\u09B0 \u09AC\u0987"))
    }

    @Test
    fun ambiguousFirstNameIsMaskedSeparatelyAndFlagged() {
        val s = session("Rahul Sharma", "Rahul Verma")
        val r = s.maskText("Rahul Sharma and Rahul Verma met. Rahul paid.")
        assertEquals("PERSON_1 and PERSON_2 met. PERSON_3 paid.", r.text)
        assertTrue(ReviewReason.AMBIGUOUS_NAME in r.reviewReasons)
    }

    @Test
    fun differentSpellingsOfOneNameShareAnAliasButSimilarNamesDoNot() {
        val s = session("Rahul Sharma", "Rahul")
        assertEquals("PERSON_1, PERSON_1 and PERSON_2", s.mask("Rahul Sharma, rahul sharma and Rahul"))
    }

    @Test
    fun confirmedMergeSharesAnAlias() {
        val s = session("Rahul Sharma", "Rahul", merges = listOf(setOf("Rahul Sharma", "Rahul")))
        assertEquals("PERSON_1 and PERSON_1", s.mask("Rahul Sharma and Rahul"))
    }

    @Test
    fun mentionsAndNicknamesAreMasked() {
        val s = session("Rahul Sharma", nicknames = mapOf("Bablu" to "Rahul Sharma", "Pinto" to null))
        assertEquals("@PERSON_1 ask PERSON_1 and PERSON_2", s.mask("@rahul ask Bablu and Pinto"))
    }

    @Test
    fun aliasesAreNotSharedBetweenChats() {
        val a = session("Zed", "Asha")
        val b = session("Asha")
        assertEquals("PERSON_2", a.mask("Zed").let { a.mask("Asha") })
        assertEquals("PERSON_1", b.mask("Asha"))
    }

    @Test
    fun emojiSequencesAndAccentsSurviveMasking() {
        val woman = "\uD83D\uDC69\u200D\uD83D\uDCBB"
        val text = "$woman Caf\u00E9 at 5 PM, call $mobile"
        assertEquals("$woman Caf\u00E9 at 5 PM, call PHONE_1", session().mask(text))
    }

    @Test
    fun tagMapRestoresAliasesForDisplayAndNeverPrintsValues() {
        val s = session("Rahul Sharma")
        s.mask("Rahul Sharma called $mobile")
        val map = s.tagMap()
        assertEquals("Rahul Sharma called $mobile", map.restore("PERSON_1 called PHONE_1"))
        assertFalse(map.toString().contains("Rahul"))
        assertFalse(map.entries.values.first().toString().contains("Rahul"))
    }
}
