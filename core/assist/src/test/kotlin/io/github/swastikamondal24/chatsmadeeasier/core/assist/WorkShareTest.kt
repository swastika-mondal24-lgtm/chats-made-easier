package io.github.swastikamondal24.chatsmadeeasier.core.assist

import org.junit.Assert.assertEquals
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
}
