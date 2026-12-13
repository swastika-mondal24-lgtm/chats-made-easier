package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import java.time.LocalDateTime
import kotlin.math.sqrt

/** How active one member was in the chosen period. Exact counts, no model. */
data class Activity(val member: Alias, val messages: Int, val activeDays: Int, val lastActive: LocalDateTime?) {
    /**
     * How much work to lean on this member. Active days count most (someone
     * around every day can pick things up); message count is square-rooted so
     * one very chatty member does not get everything.
     */
    val weight: Double get() = if (messages == 0) 0.0 else activeDays + sqrt(messages.toDouble())
}

data class Assignment(val member: Alias, val tasks: List<String>, val activity: Activity)

/** Tasks per active member; [inactive] wrote nothing in the period and got none. */
data class WorkSplit(val assignments: List<Assignment>, val inactive: List<Alias>, val unassigned: List<String>)

/**
 * Shares tasks among members by recent activity.
 *
 * Done in code, not by the model, on purpose: the split must be fair,
 * repeatable and explainable ("PERSON_2 was active on 9 of the last 30 days"),
 * and a 2-4B model is poor at counting and balancing. The model is used only
 * to word the announcement ([Prompts.announce]).
 *
 * Algorithm (weighted round robin, like scheduling by priority): give each
 * task to the member with the lowest (tasks already given + 1) / weight; ties
 * go to the more active member. Tasks keep the order the person typed them,
 * so the first (usually most important) go to the most active members.
 */
object WorkShare {
    const val MAX_TASKS = 30
    private const val MAX_TASK_CHARS = 120
    private val BULLET = Regex("^\\s*(?:\\d{1,2}[.)]|[-*\\u2022])\\s*")

    /** One task per line; bullets and numbers removed; blank lines and repeats dropped. */
    fun tasks(text: String): List<String> = text.lineSequence()
        .map { BULLET.replace(it, "").trim().take(MAX_TASK_CHARS) }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(MAX_TASKS)
        .toList()

    /** Activity of every one of [members] in [inPeriod] (members with no messages included, at zero). */
    fun activity(members: List<Alias>, inPeriod: List<AnalysisMessage>): List<Activity> {
        val bySender = inPeriod.filter { it.kind.countsAsContribution && it.senderAlias != null }
            .groupBy { it.senderAlias!! }
        return members.map { alias ->
            val own = bySender[alias].orEmpty()
            Activity(
                alias,
                own.size,
                own.mapTo(HashSet()) {
                    it.dateTime.toLocalDate()
                }.size,
                own.maxOfOrNull { it.dateTime }
            )
        }.sortedWith(compareByDescending<Activity> { it.weight }.thenBy { it.member.value })
    }

    /** [excluded]: members the person took out (for example themselves, or someone away). */
    fun split(tasks: List<String>, activity: List<Activity>, excluded: Set<Alias> = emptySet()): WorkSplit {
        val active = activity.filter { it.weight > 0 && it.member !in excluded }
        val inactive = activity.filter { it.weight == 0.0 && it.member !in excluded }.map { it.member }
        if (active.isEmpty()) return WorkSplit(emptyList(), inactive, tasks)
        val given = active.associate { it.member to ArrayList<String>() }
        for (task in tasks) {
            val pick = active.minWith(
                compareBy<Activity> { (given.getValue(it.member).size + 1) / it.weight }.thenByDescending { it.weight }
            )
            given.getValue(pick.member) += task
        }
        return WorkSplit(active.map { Assignment(it.member, given.getValue(it.member), it) }, inactive, emptyList())
    }
}
