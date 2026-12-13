package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.assist.Chats.P1
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Chats.P2
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Chats.P3
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Chats.P4
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Chats.msg
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Questions about people: reading the question, counting evidence, and the model step. Synthetic chats only. */
class PeopleTest {
    /** A fest committee: PERSON_1 organises merchandise, PERSON_2 delivers, PERSON_3 is rude, PERSON_4 jokes. */
    private val fest = listOf(
        msg(1, P1, "guys merch ka plan: tshirts and hoodies. let's finalise the design by friday"),
        msg(2, P1, "PERSON_2 can you get quotes from 3 vendors for the tshirts?"),
        msg(3, P2, "haan main vendors se baat kar lunga"),
        msg(4, P3, "this design is stupid, who even made it"),
        msg(5, P4, "design itna bura bhi nahi hai, hoodie pe meme daal do"),
        msg(6, P1, "hahaha"),
        msg(7, P2, "quotes bhej diye, sabse sasta 350 per tshirt"),
        msg(8, P1, "thanks PERSON_2! PERSON_3 please check the sizes list"),
        msg(9, P3, "WHY IS THIS ALWAYS ON ME"),
        msg(10, P1, "merch update? PERSON_3 sizes list kab tak?"),
        msg(11, P3, "whatever, kal bhej dunga"),
        msg(12, P2, "order done for 40 tshirts, payment bhi kar diya"),
        msg(13, P4, "canteen chalein?"),
        msg(14, P2, "done, see you there")
    )

    @Test
    fun readsTheQuestion() {
        val responsible = People.question("who is the most responsible person?")!!
        assertEquals(Trait.RESPONSIBLE, responsible.trait)
        assertFalse(responsible.least)
        assertEquals("", responsible.topic)

        val lead = People.question("who is taking the lead on merchandise")!!
        assertEquals(Trait.LEADING, lead.trait)
        assertEquals("merchandise", lead.topic)

        assertEquals(Trait.RUDE, People.question("who is rude")!!.trait)
        assertEquals(Trait.RUDE, People.question("group mein sabse badtameez kaun hai")!!.trait)
        val lazy = People.question("who is the laziest")!!
        assertEquals(Trait.RESPONSIBLE, lazy.trait)
        assertTrue(lazy.least)
        assertEquals(Trait.FUNNY, People.question("sabse funny kaun hai")!!.trait)
        assertEquals(Trait.INVOLVED, People.question("who talks most about the trip")!!.trait)

        val compare = People.question("is PERSON_2 or PERSON_3 more responsible")!!
        assertEquals(setOf(P2, P3), compare.among)

        // Ordinary questions stay ordinary: no trait, no ranking.
        assertNull(People.question("who is coming tomorrow?"))
        assertNull(People.question("when is the report due"))
    }

    @Test
    fun leadingOnATopicCountsOnlyThatConversation() {
        val ranking = People.rank(fest, People.question("who is taking the lead on merchandise")!!)
        assertEquals(P1, ranking.standings.first().member)
        val first = ranking.standings.first()
        assertTrue((first.counts[Signal.ASSIGN] ?: 0) >= 2)
        assertTrue(first.evidence.isNotEmpty() && first.evidence.size <= People.EVIDENCE_PER_PERSON)
        // The canteen message is not about merchandise and is not counted.
        assertTrue(ranking.standings.none { s -> s.evidence.any { it.message.sequence == 13L } })
    }

    @Test
    fun responsibleRewardsPromisesKeptAndRudeFindsInsults() {
        val responsible = People.rank(fest, People.question("who is most responsible")!!)
        assertEquals(P2, responsible.standings.first().member)
        assertTrue((responsible.standings.first().counts[Signal.DONE] ?: 0) >= 2)

        val rude = People.rank(fest, People.question("who is rude")!!)
        assertEquals(P3, rude.standings.first().member)
        val counts = rude.standings.first().counts
        assertEquals(1, counts[Signal.RUDE])
        assertEquals(1, counts[Signal.SHOUT])
        assertEquals(1, counts[Signal.DISMISS])
    }

    @Test
    fun thanksAndLaughsCountForThePersonThankedOrLaughedAt() {
        val funny = People.rank(fest, People.question("who is the funniest")!!)
        assertEquals(P4, funny.standings.single().member)
        val helpful = People.rank(fest, People.question("who is most helpful")!!)
        assertTrue((helpful.standings.first { it.member == P2 }.counts[Signal.THANKED] ?: 0) == 1)
    }

    @Test
    fun theModelReadsCountsAndEvidenceAsTagsAndCitesThem() = runBlocking {
        val prompts = ArrayList<String>()
        val model = TextGenerator { prompt, _, _ ->
            prompts += prompt
            "PERSON_2 is the most responsible: promised quotes [2] and placed the order [4][99]."
        }
        val answer = Assistant(model).ask(fest, "Who is most responsible, Ravi or Meena?", Chats.NAMES)
        val prompt = prompts.single()
        assertFalse(prompt.contains("Ravi") || prompt.contains("Meena"))
        assertTrue(prompt.contains("- PERSON_2 ("))
        assertTrue(prompt.contains("reports of work done"))
        assertEquals(setOf(P2, P3), answer.people!!.question.among)
        assertEquals(listOf(2, 4), answer.sources.map { it.first })
        assertFalse(answer.text.contains("[99]"))
    }

    @Test
    fun withoutAModelThePeopleRankingStillComesBack() = runBlocking {
        val answer = Assistant(null).ask(fest, "who is rude", Chats.NAMES)
        assertEquals("", answer.text)
        assertEquals(P3, answer.people!!.standings.first().member)
        assertTrue(Assistant(null).isAboutPeople("who is rude", Chats.NAMES))
        assertFalse(Assistant(null).isAboutPeople("when do we meet", Chats.NAMES))
    }
}
