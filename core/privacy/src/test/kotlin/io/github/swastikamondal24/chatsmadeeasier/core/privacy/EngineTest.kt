package io.github.swastikamondal24.chatsmadeeasier.core.privacy

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.ChatId
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import io.github.swastikamondal24.chatsmadeeasier.core.model.ParseStatus
import io.github.swastikamondal24.chatsmadeeasier.core.model.PrivacyStatus
import io.github.swastikamondal24.chatsmadeeasier.core.model.RawMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.TimestampPrecision
import java.time.LocalDateTime
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The building blocks and the session as a whole. */
class EngineTest {
    private fun raw(
        text: String,
        sender: String? = "Asha Rao",
        kind: MessageKind = MessageKind.TEXT,
        sequence: Long = 0
    ) = RawMessage(
        sequence,
        LocalDateTime.of(2026, 4, 23, 10, 0),
        TimestampPrecision.MINUTE,
        sender,
        text,
        kind,
        1..1,
        ParseStatus.VALID
    )

    @Test
    fun checksums() {
        val r = Random(3)
        repeat(100) {
            assertTrue(Checksums.verhoeff(Synthetic.aadhaar(r)))
            assertFalse(Checksums.verhoeff(Synthetic.aadhaarBadChecksum(r)))
            assertTrue(Checksums.luhn(Synthetic.card(r)))
        }
        assertFalse(Checksums.luhn("1"))
    }

    @Test
    fun foldingMapsBackToOriginalPositions() {
        val text = "a\u200B\u0967\u0968 \uFF21"
        val t = DetectionText.of(text)
        assertEquals("a12 A", t.folded)
        assertEquals(0, t.originalStart(0))
        assertEquals(2, t.originalStart(1))
        assertEquals(text.length, t.originalEnd(5))
    }

    @Test
    fun maskingAMessageMasksSenderAndText() {
        val s = session("Asha Rao", "Kabir Sen")
        val outcome = s.mask(raw("Kabir, call Asha"), parserVersion = 1) as MaskOutcome.Masked
        assertEquals("PERSON_1", outcome.message.senderAlias?.value)
        assertEquals("PERSON_2, call PERSON_1", outcome.message.maskedText)
        assertEquals(PrivacyStatus.MASKED, outcome.message.privacyStatus)
    }

    @Test
    fun systemEventsAreMaskedToo() {
        val s = session("Asha Rao", "Kabir Sen")
        val outcome = s.mask(raw("Asha Rao added Kabir Sen", sender = null, kind = MessageKind.MEMBER_JOINED), 1)
        val message = (outcome as MaskOutcome.Masked).message
        assertNull(message.senderAlias)
        assertEquals("PERSON_1 added PERSON_2", message.maskedText)
    }

    @Test
    fun unknownSenderIsAddedAndFlagged() {
        val s = session("Asha Rao")
        val outcome = s.mask(raw("hi", sender = "Zoya Khan"), 1) as MaskOutcome.Masked
        assertEquals(PrivacyStatus.REVIEW_REQUIRED, outcome.message.privacyStatus)
        assertTrue(ReviewReason.NEW_PARTICIPANT in outcome.reviewReasons)
        assertEquals("PERSON_1 said", s.mask("Zoya said"))
    }

    @Test
    fun failureIsClosedAndCarriesNoText() {
        val broken = object : PiiDetector {
            override val name = "broken"
            override val supportedTypes = setOf(PiiType.PHONE)
            override fun detect(input: DetectionInput): List<PiiDetection> = error("boom: " + input.text.original)
        }
        val s = PrivacySession(ChatId.random(), ParticipantDirectory.EMPTY, detectors = listOf(broken))
        val outcome = s.mask(raw("secret text", sequence = 7), 1)
        assertTrue(outcome is MaskOutcome.Failed)
        assertEquals(7L, (outcome as MaskOutcome.Failed).sequence)
        assertFalse(outcome.toString().contains("secret"))
    }

    @Test
    fun policyCannotDisableEssentialCategories() {
        val error = runCatching { PrivacyPolicy.custom(show = setOf(PiiType.PHONE)) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun personalAmountsAreVisibleByDefaultAndMaskableByPolicy() {
        val text = "my salary is \u20B985,000 and the trip costs \u20B92,000"
        assertEquals(text, session().mask(text))
        val strict = session(policy = PrivacyPolicy.custom(alsoMask = setOf(PiiType.PERSONAL_AMOUNT)))
        assertEquals("my salary is AMOUNT_1 and the trip costs \u20B92,000", strict.mask(text))
    }

    @Test
    fun optionalCategoriesCanBeShown() {
        val text = "car WB 02 AB 1234"
        assertEquals("car VEHICLE_1", session().mask(text))
        assertEquals(text, session(policy = PrivacyPolicy.custom(show = setOf(PiiType.VEHICLE))).mask(text))
    }

    @Test
    fun credentialsAreMasked() {
        val s = session()
        assertEquals("password is SECRET_1.", s.mask("password is hunter22."))
        assertEquals("ATM PIN SECRET_2 dont tell", s.mask("ATM PIN 4821 dont tell"))
        assertEquals("I forgot my password again", s.mask("I forgot my password again"))
        assertEquals("pin this message", s.mask("pin this message"))
        assertEquals("your OTP is OTP_1", s.mask("your OTP is 482913"))
        assertEquals("482913 is your OTP".replace("482913", "OTP_1"), s.mask("482913 is your OTP"))
        assertEquals("key TOKEN_1", s.mask("key " + "sk-" + "ant-" + "a".repeat(30)))
    }

    @Test
    fun ordinaryNumbersStayVisible() {
        val text = "Meet at 10:30 on 14/04/2026, bring 2 copies. Version 2.10.3, room 204, \u20B91,20,000, 15% off."
        assertEquals(text.replace("room 204", "room ADDRESS_1"), session().mask(text))
    }

    @Test
    fun registryRestoreContinuesNumbering() {
        val first = session("Asha Rao", "Kabir Sen")
        first.mask("Kabir")
        val restored = PrivacySession(
            ChatId.random(),
            ParticipantDirectory.build(listOf("Asha Rao", "Kabir Sen")),
            registry = IdentityRegistry.restore(first.tagMap())
        )
        assertEquals("PERSON_1 and PERSON_2", restored.mask("Kabir and Asha"))
    }

    @Test
    fun `registry reuses a previous alias by lookup and numbers newcomers after reserved ones`() {
        val previous = mapOf("kabir" to Alias("PERSON_7"))
        val registry = IdentityRegistry(
            previousAlias = { type, key -> if (type == PiiType.PERSON) previous[key.substringBefore(' ')] else null },
            reserved = listOf(Alias("PERSON_7"), Alias("PERSON_9"))
        )
        assertEquals(Alias("PERSON_7"), registry.aliasFor(PiiType.PERSON, "kabir", "Kabir"))
        assertEquals(Alias("PERSON_10"), registry.aliasFor(PiiType.PERSON, "asha", "Asha"))
        // A lookup answer of the wrong category is ignored.
        val wrong = IdentityRegistry(previousAlias = { _, _ -> Alias("PHONE_1") })
        assertEquals(Alias("PERSON_1"), wrong.aliasFor(PiiType.PERSON, "asha", "Asha"))
        // The same alias is never handed to two different identities.
        val twice =
            IdentityRegistry(previousAlias = { _, _ -> Alias("PERSON_3") }, reserved = listOf(Alias("PERSON_3")))
        assertEquals(Alias("PERSON_3"), twice.aliasFor(PiiType.PERSON, "asha", "Asha"))
        assertEquals(Alias("PERSON_4"), twice.aliasFor(PiiType.PERSON, "ravi", "Ravi"))
    }

    @Test
    fun `output positions point at each alias in the masked text`() {
        val s = session("Kabir Shah", "Asha Rao")
        val phone = Synthetic.mobile(Random(4))
        val result = s.maskText("Kabir \u2014 call $phone, then Asha")
        assertEquals(3, result.spans.size)
        for (span in result.spans) {
            assertEquals(span.alias.value, result.text.substring(span.outputStart, span.outputEnd))
        }
    }
}
