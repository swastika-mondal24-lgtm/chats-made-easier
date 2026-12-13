package io.github.swastikamondal24.chatsmadeeasier.core.ingestion

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.privacyverify.FindingCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Step 9: the review session. Every chat is synthetic and built at run time. */
class ReviewSessionTest {
    private val pipeline = ImportPipeline()
    private val spelledPhone = "call me on nine eight seven six five four three two one zero"
    private val honorific = "Mr Banerjee called about the hall"

    private fun review(vararg texts: String, keepOriginals: Boolean = true): Pair<ReviewSession, ImportResult> {
        val chat = TestSupport.chat(texts.mapIndexed { i, t -> (if (i % 2 == 0) "Asha Rao" else "Ravi Kumar") to t })
        val r = pipeline.run(TestSupport.text(chat), ImportOptions(keepOriginals = keepOriginals))
        assertTrue("$r", r is ImportResult.ReviewRequired)
        return (r as ImportResult.ReviewRequired).pending.startReview() to r
    }

    private fun ReviewSession.item(sequence: Long) = items().first { it.sequence == sequence }

    private fun ReviewSession.ok(action: ReviewAction) {
        val r = apply(action, revision)
        assertTrue("$action -> $r", r is ActionResult.Applied)
    }

    private fun ReviewSession.verified(): FinishResult.Verified {
        val r = finish(revision)
        assertTrue("$r", r is FinishResult.Verified)
        return r as FinishResult.Verified
    }

    @Test fun `a blocked finding is masked through the engine and the chat then verifies`() {
        val (s, _) = review(spelledPhone, "see you at the station")
        val item = s.item(0)
        assertTrue(item.blocked)
        val f = item.findings.single()
        assertEquals(FindingCategory.PHONE, f.category)
        assertFalse("blocked findings cannot be dismissed", f.canMarkNotSensitive)
        assertEquals(
            ActionResult.Rejected(Rejection.NOT_ALLOWED),
            s.apply(ReviewAction.NotSensitive(0, f.id), s.revision)
        )

        s.ok(ReviewAction.Mask(0, f.id))
        assertEquals(0, s.remaining)
        val v = s.verified()
        val text = v.conversation.messages.first { it.sequence == 0L }.maskedText
        assertEquals("call me on PHONE_1", text)
        assertEquals(1, v.decisions.masked)
        // The new alias is in the display layer, with the words the person wrote.
        val revealed = s.display.reveal(Alias("PHONE_1"))
        assertNotNull(revealed)
        assertEquals("nine eight seven six five four three two one zero", revealed!!.value)
        assertEquals(DisplayRisk.CONTACT, revealed.risk)
    }

    @Test fun `not sensitive is allowed only for a medium name-like finding and is counted`() {
        val (s, _) = review(honorific, "see you at the station")
        val f = s.item(0).findings.single()
        assertTrue(f.canMarkNotSensitive)
        s.ok(ReviewAction.NotSensitive(0, f.id))
        val v = s.verified()
        assertEquals(1, v.conversation.personApproved)
        assertEquals(honorific, v.conversation.messages.first { it.sequence == 0L }.maskedText)
    }

    @Test fun `an action on an old revision is rejected`() {
        val (s, _) = review(honorific, spelledPhone)
        val old = s.revision
        val f = s.item(0).findings.single()
        s.ok(ReviewAction.Exclude(1))
        assertEquals(ActionResult.Rejected(Rejection.STALE_REVISION), s.apply(ReviewAction.Mask(0, f.id), old))
        assertEquals(FinishResult.Rejected(Rejection.STALE_REVISION), s.finish(old))
    }

    @Test fun `excluded messages leave analysis but stay readable in the original view`() {
        val (s, r) = review(spelledPhone, "see you at the station")
        s.ok(ReviewAction.Exclude(0))
        val v = s.verified()
        assertEquals(1, v.conversation.excludedMessages)
        assertTrue(v.conversation.messages.none { it.sequence == 0L })
        val display = (r as ImportResult.ReviewRequired).display
        assertEquals(spelledPhone, display.original(0)?.text)
    }

    @Test fun `undo restores the text, the findings and the counts`() {
        val (s, _) = review(spelledPhone, "see you at the station")
        val f = s.item(0).findings.single()
        s.ok(ReviewAction.Mask(0, f.id))
        assertEquals(0, s.remaining)
        s.ok(ReviewAction.Undo)
        assertEquals(1, s.remaining)
        assertEquals(spelledPhone, s.item(0).message.maskedText)
        assertEquals(0, s.decisions.masked)
        assertEquals(ActionResult.Rejected(Rejection.NOTHING_TO_UNDO), s.apply(ReviewAction.Undo, s.revision))
    }

    @Test fun `mask everywhere masks the same value in every open message with one alias`() {
        val (s, _) = review(honorific, "ok", honorific)
        val f = s.item(0).findings.single()
        assertEquals(1, f.sameValueElsewhere)
        s.ok(ReviewAction.MaskEverywhere(0, f.id))
        assertEquals(0, s.remaining)
        val v = s.verified()
        val texts = v.conversation.messages.filter { it.sequence == 0L || it.sequence == 2L }.map { it.maskedText }
        assertEquals(1, texts.toSet().size)
        assertFalse(texts[0].contains("Banerjee"))
    }

    @Test fun `finish with open messages reports what is left and verifies nothing`() {
        val (s, _) = review(spelledPhone, honorific)
        val r = s.finish(s.revision)
        assertEquals(FinishResult.StillNeedsReview(2, s.revision), r)
    }

    @Test fun `leave out all remaining excludes only open messages`() {
        val (s, _) = review(spelledPhone, honorific, "see you at the station")
        s.ok(ReviewAction.ExcludeAllRemaining)
        val v = s.verified()
        assertEquals(2, v.conversation.excludedMessages)
        assertEquals(listOf(2L), v.conversation.messages.map { it.sequence })
    }

    @Test fun `a finished review accepts no more changes`() {
        val (s, _) = review(honorific, "ok")
        s.ok(ReviewAction.Exclude(0))
        s.verified()
        assertEquals(ActionResult.Rejected(Rejection.FINISHED), s.apply(ReviewAction.Undo, s.revision))
    }

    @Test fun `text that looks like an alias is an engine flag the person can confirm`() {
        val (s, _) = review("please ask PERSON_1 about it", "ok")
        val item = s.item(0)
        assertTrue(
            "${item.engineFlags}",
            EngineFlag.PLACEHOLDER_COLLISION in item.engineFlags || item.findings.isNotEmpty()
        )
        if (EngineFlag.PLACEHOLDER_COLLISION in item.engineFlags && item.findings.isEmpty()) {
            s.ok(ReviewAction.ConfirmEngineFlags(0))
            assertEquals(0, s.remaining)
        }
    }

    @Test fun `display reveal never changes the session`() {
        val (s, r) = review(spelledPhone, "ok")
        val before = s.revision
        val display = (r as ImportResult.ReviewRequired).display
        display.reveal(Alias("PERSON_1"))
        display.dictionary(s.currentMessages().map { it.sequence to it.maskedText })
        assertEquals(before, s.revision)
        assertEquals(1, s.remaining)
    }

    @Test fun `originals are kept only on request and secrets in them are marked`() {
        val (_, without) = review(spelledPhone, "ok", keepOriginals = false)
        assertFalse((without as ImportResult.ReviewRequired).display.originalsAvailable)
        assertNull(without.display.original(0))

        val (_, with) = review(spelledPhone, "my otp is 482913 do not share", keepOriginals = true)
        val display = (with as ImportResult.ReviewRequired).display
        assertTrue(display.originalsAvailable)
        val otp = display.original(1)!!
        assertTrue("an engine-masked OTP is a hidden range", otp.secretRanges.isNotEmpty())
        assertEquals("482913", otp.text.substring(otp.secretRanges[0].first, otp.secretRanges[0].last + 1))
    }

    @Test fun `the dictionary lists names with their counts`() {
        val (s, r) = review(spelledPhone, "ok", "see you Ravi")
        val entries = (r as ImportResult.ReviewRequired).display.dictionary(
            s.currentMessages().map { it.sequence to it.maskedText }
        )
        val names = entries.filter { it.kind == ValueKind.NAME }
        assertTrue(names.any { it.value == "Asha Rao" })
        assertTrue(names.any { it.value.startsWith("Ravi") && it.occurrences >= 1 })
    }

    @Test fun `the policy refuses not sensitive for contact and secret categories`() {
        val (s, _) = review(spelledPhone, "ok")
        val f = s.item(0).findings.single()
        assertFalse(f.canMarkNotSensitive)
    }

    // ---- step 13c: keep as it is -------------------------------------------

    @Test fun `keep as it is leaves the text unmasked, survives the full re-check and is counted`() {
        val (s, _) = review(spelledPhone, "see you at the station")
        val f = s.item(0).findings.single()
        assertFalse(f.canMarkNotSensitive)
        assertTrue("a phone number can be kept by choice", f.canKeepAsIs)
        s.ok(ReviewAction.KeepAsIs(0, f.id))
        assertEquals(0, s.remaining)
        val v = s.verified()
        assertEquals(spelledPhone, v.conversation.messages.first { it.sequence == 0L }.maskedText)
        assertEquals(1, v.decisions.keptAsIs)
        assertEquals("kept is not the same as not sensitive", 0, v.decisions.markedNotSensitive)
        assertEquals(0, v.decisions.masked)
        assertEquals(1, v.conversation.personApproved)
    }

    @Test fun `keep as it is can be undone`() {
        val (s, _) = review(spelledPhone, "ok")
        val f = s.item(0).findings.single()
        s.ok(ReviewAction.KeepAsIs(0, f.id))
        assertEquals(0, s.remaining)
        assertEquals(1, s.decisions.keptAsIs)
        s.ok(ReviewAction.Undo)
        assertEquals(1, s.remaining)
        assertEquals(0, s.decisions.keptAsIs)
    }

    @Test fun `keep everywhere keeps the same value in every open message`() {
        val (s, _) = review(spelledPhone, "ok", spelledPhone)
        assertEquals(2, s.items().size)
        val f = s.item(0).findings.single()
        assertEquals(1, f.sameValueElsewhere)
        s.ok(ReviewAction.KeepAsIs(0, f.id, everywhere = true))
        assertEquals(0, s.remaining)
        assertEquals(2, s.decisions.keptAsIs)
        val v = s.verified()
        assertEquals(spelledPhone, v.conversation.messages.first { it.sequence == 2L }.maskedText)
    }

    @Test fun `an unknown finding cannot be kept`() {
        val (s, _) = review(spelledPhone, "ok")
        assertEquals(
            ActionResult.Rejected(Rejection.UNKNOWN_FINDING),
            s.apply(ReviewAction.KeepAsIs(0, "no-such-finding"), s.revision)
        )
    }

    @Test fun `secrets need a second yes on screen, contact details do not`() {
        assertTrue(ReviewPolicy.needsConfirmToKeep(FindingCategory.CARD))
        assertTrue(ReviewPolicy.needsConfirmToKeep(FindingCategory.CREDENTIAL))
        assertTrue(ReviewPolicy.needsConfirmToKeep(FindingCategory.BANK))
        assertTrue(ReviewPolicy.needsConfirmToKeep(FindingCategory.GOVERNMENT_ID))
        assertFalse(ReviewPolicy.needsConfirmToKeep(FindingCategory.PHONE))
        assertFalse(ReviewPolicy.needsConfirmToKeep(FindingCategory.URL))
    }

    @Test fun `names and links are what the screen may show, never phone numbers`() {
        // Built at run time, so no phone-number-shaped literal sits in the source (privacy guard).
        val phone = "98765" + " " + "43210"
        val chat = TestSupport.chat(
            listOf(
                "Asha Rao" to "notes are here https://example.com/r/physics",
                "Ravi Kumar" to "thanks Asha, my number is $phone"
            )
        )
        val r = pipeline.run(TestSupport.text(chat), ImportOptions(keepOriginals = true))
        assertTrue("$r", r is ImportResult.Ready)
        val ready = r as ImportResult.Ready
        val messages = ready.conversation.messages
        val values = ready.display.namesAndLinks(messages.map { it.maskedText }, messages.mapNotNull { it.senderAlias })
        val link = values.entries.single { it.key.category == "URL" }
        assertEquals("https://example.com/r/physics", link.value)
        assertTrue("members' names are included", "Asha Rao" in values.values)
        assertTrue("phone numbers are not", values.keys.none { it.category == "PHONE" })
        assertTrue(messages.any { "PHONE_" in it.maskedText })
    }
}
