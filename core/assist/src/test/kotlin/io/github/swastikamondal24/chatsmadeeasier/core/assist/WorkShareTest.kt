package io.github.swastikamondal24.chatsmadeeasier.core.assist

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkShareTest {
    private val members = listOf(Chats.P1, Chats.P2, Chats.P3, Chats.P4)

    @Test
    fun tasksAreReadOnePerLine() {
        assertEquals(listOf("slides", "report", "demo"), WorkShare.tasks("1. slides\n- report\n\n* demo\nslides"))
    }

    @Test
    fun moreActiveMembersGetMoreButNotEverything() {
        // PERSON_1 wrote on 5 days, PERSON_2 on 1 day, PERSON_3 once, PERSON_4 never.
        val messages = (0L until 5L).flatMap { d ->
            List(4) { i -> Chats.msg(d * 10 + i, Chats.P1, "hi", minutes = d * 24 * 60 + i) }
        } + Chats.msg(100, Chats.P2, "a") + Chats.msg(101, Chats.P2, "b") + Chats.msg(102, Chats.P3, "c")
        val activity = WorkShare.activity(members, messages)
        assertEquals(listOf(Chats.P1, Chats.P2, Chats.P3, Chats.P4), activity.map { it.member })
        val split = WorkShare.split(listOf("t1", "t2", "t3", "t4", "t5", "t6"), activity)
        val counts = split.assignments.associate { it.member to it.tasks.size }
        assertEquals(6, counts.values.sum())
        assertEquals("t1", split.assignments.first { it.member == Chats.P1 }.tasks.first())
        assert(counts.getValue(Chats.P1) > counts.getValue(Chats.P3))
        assert(counts.getValue(Chats.P3) >= 1)
        assertEquals(listOf(Chats.P4), split.inactive)
    }

    @Test
    fun excludedAndNobodyActive() {
        val activity = WorkShare.activity(members, listOf(Chats.msg(1, Chats.P1, "hi")))
        val split = WorkShare.split(listOf("a", "b"), activity, excluded = setOf(Chats.P1))
        assertEquals(listOf("a", "b"), split.unassigned)
        assertEquals(emptyList<Any>(), split.assignments)
    }

    private val committee = listOf(
        Chats.msg(1, Chats.P1, "guys we need to book the hall for the fest"),
        Chats.msg(2, Chats.P2, "sponsors ka kya hua? someone has to call the sponsors"),
        Chats.msg(3, Chats.P2, "I spoke to two sponsors already, waiting for their reply"),
        Chats.msg(4, Chats.P3, "poster kaun banayega?"),
        Chats.msg(5, Chats.P4, "poster main bana dungi"),
        Chats.msg(6, Chats.P1, "ok"),
        Chats.msg(7, Chats.P3, "sponsors ke liye deck bhi banana hai"),
        Chats.msg(8, Chats.P1, "canteen chalein?")
    )

    @Test
    fun findsToDosInTheChat() {
        val found = WorkShare.findTasks(committee)
        assertEquals(
            listOf(
                "guys we need to book the hall for the fest",
                "sponsors ka kya hua? someone has to call the sponsors",
                "sponsors ke liye deck bhi banana hai"
            ),
            found
        )
    }

    @Test
    fun aClaimedTaskGoesToWhoeverSaidTheyWouldDoItAndTopicFitCounts() {
        val activity = WorkShare.activity(members, committee)
        val split = WorkShare.split(
            listOf("poster", "sponsors follow-up", "hall booking"),
            activity,
            messages = committee
        )
        val byTask = split.assignments.flatMap { a -> a.tasks.mapIndexed { i, t -> t to (a.member to a.reasons[i]) } }
            .toMap()
        assertEquals(Chats.P4, byTask.getValue("poster").first)
        assertEquals(Why.CLAIMED, byTask.getValue("poster").second.why)
        assertEquals(5L, byTask.getValue("poster").second.sequence)
        assertEquals(Chats.P2, byTask.getValue("sponsors follow-up").first)
        assertEquals(Why.TOPIC, byTask.getValue("sponsors follow-up").second.why)
    }

    @Test
    fun aTaskCanBeMovedByHand() {
        val activity = WorkShare.activity(members, committee)
        val split = WorkShare.split(listOf("poster", "hall booking"), activity, messages = committee)
        val moved = WorkShare.move(split, "poster", Chats.P1)
        val p1 = moved.assignments.first { it.member == Chats.P1 }
        assertEquals(Why.MOVED, p1.reasons[p1.tasks.indexOf("poster")].why)
        assertEquals(1, moved.assignments.sumOf { a -> a.tasks.count { it == "poster" } })
        assertEquals(p1.tasks.size, p1.reasons.size)
    }

    @Test
    fun theModelsSubtasksFollowTheRuleOrAreSharedByTheChosenCriterion() = runBlocking {
        val prompts = ArrayList<String>()
        val model = TextGenerator { prompt, _, _ ->
            prompts += prompt
            if (prompt.contains("Follow this rule")) {
                "1. Book the hall | PERSON_1\n2. Design the poster | PERSON_9\n3. Call the sponsors | person_2\n4. Book the hall"
            } else {
                "1. Book the hall\n2. Design the poster\n3. Call the sponsors\n4. Buy snacks"
            }
        }
        val activity = WorkShare.activity(members, committee)
        val (tasks, split) = Assistant(model).subtasks(
            committee,
            "organise the fest",
            "hall to Asha Verma",
            Chats.NAMES,
            activity,
            emptySet(),
            Criterion.ACTIVITY
        )
        assertTrue("names become tags", prompts.single().contains("PERSON_1") && !prompts.single().contains("Asha"))
        assertEquals(listOf("Book the hall", "Design the poster", "Call the sponsors"), tasks)
        val owner = split.assignments.associate { a -> a.member to a.tasks }
        assertTrue("Book the hall" in owner.getValue(Chats.P1))
        assertTrue("Call the sponsors" in owner.getValue(Chats.P2)) // tag case is tolerated
        // PERSON_9 is not in the group: the poster is shared out by code instead.
        assertEquals(1, split.assignments.sumOf { a -> a.tasks.count { it == "Design the poster" } })

        val (even, evenSplit) = Assistant(model).subtasks(
            committee,
            "organise the fest",
            "",
            Chats.NAMES,
            activity,
            emptySet(),
            Criterion.EVEN
        )
        assertEquals(4, even.size)
        assertTrue(evenSplit.assignments.all { it.tasks.size == 1 })
        assertTrue(evenSplit.assignments.flatMap { it.reasons }.all { it.why == Why.EVEN })
    }
}
