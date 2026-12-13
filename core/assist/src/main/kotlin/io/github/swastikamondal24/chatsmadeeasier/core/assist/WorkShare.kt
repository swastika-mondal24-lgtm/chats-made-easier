package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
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

/** Why a task went to a member (step 13d), shown under the task. */
enum class Why {
    /** They said in the chat they would do it ([Reason.sequence] is that message). */
    CLAIMED,

    /** They talked about it ([Reason.count] messages) and were not overloaded. */
    TOPIC,

    /** Shared by activity. */
    ACTIVITY,

    /** The person moved it by hand. */
    MOVED,

    /** The model gave it following the person's own rule ("design work to PERSON_3"). */
    RULE,

    /** Shared evenly, as the person chose. */
    EVEN
}

/**
 * How to share tasks (step 13e), chosen by the person:
 * [ACTIVITY] leans on whoever is around most (the default);
 * [EXPERIENCE] leans much harder on who talked about the task's subject;
 * [EVEN] gives everyone the same number, in turn.
 */
enum class Criterion { ACTIVITY, EXPERIENCE, EVEN }

data class Reason(val why: Why, val count: Int = 0, val sequence: Long? = null)

/** [reasons] runs alongside [tasks]: reasons[i] says why tasks[i] went to [member]. */
data class Assignment(
    val member: Alias,
    val tasks: List<String>,
    val activity: Activity,
    val reasons: List<Reason> = tasks.map { Reason(Why.ACTIVITY) }
)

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
 * Step 13d, in order for each task:
 * 1. Claimed: someone said in the chat they would do it ("poster main bana
 *    dungi" for the task "poster") goes to them. The newest such promise wins.
 * 2. Otherwise weighted round robin (like scheduling by priority): the member
 *    with the lowest (tasks already given + 1) / weight gets it, where talking
 *    about the task's subject raises the weight (fit), so the person who
 *    discussed the sponsors gets "sponsor follow-up", unless they already
 *    have much more than others. Ties go to the more active member.
 * Tasks keep the order typed, so the first (usually most important) go to
 * the most active members. The person can then move any task ([move]).
 */
object WorkShare {
    const val MAX_TASKS = 30
    const val MAX_FOUND = 15
    private const val MAX_TASK_CHARS = 120
    private const val FIT_BONUS = 0.6
    private const val EXPERIENCE_BONUS = 3.0
    private const val MIN_FIT_SHOWN = 2

    /** Messages read back when looking for tasks and promises: the newest. */
    private const val SCAN = 400
    private val BULLET = Regex("^\\s*(?:\\d{1,2}[.)]|[-*\\u2022])\\s*")

    /** Words that say what kind of job it is, not what it is about: never matched on their own. */
    private val GENERIC = setOf(
        "make", "do", "get", "bring", "buy", "send", "book", "prepare", "create", "write", "call", "collect", "take",
        "the", "and", "for", "with", "from", "task", "work", "kaam", "karna", "karo", "banana", "bana", "lana", "la",
        "lena", "bhejna", "bhej", "hai", "ka", "ki", "ke", "ko", "aur", "someone", "need", "needs", "have", "has",
        "should", "must", "will", "who", "kaun", "kon", "koi", "karega", "karegi", "pending", "todo", "guys", "pls",
        "please", "plz", "also", "bhi", "yaar"
    )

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

    /**
     * [excluded]: members the person took out (for example themselves, or
     * someone away). [messages]: the period's messages, for claims and topic
     * fit; empty means activity only, as before step 13d.
     */
    fun split(
        tasks: List<String>,
        activity: List<Activity>,
        excluded: Set<Alias> = emptySet(),
        messages: List<AnalysisMessage> = emptyList(),
        criterion: Criterion = Criterion.ACTIVITY,
        fixed: Map<String, Alias> = emptyMap()
    ): WorkSplit {
        val active = activity.filter { it.weight > 0 && it.member !in excluded }
        val inactive = activity.filter { it.weight == 0.0 && it.member !in excluded }.map { it.member }
        if (active.isEmpty()) return WorkSplit(emptyList(), inactive, tasks)
        val given = active.associate { it.member to ArrayList<Pair<String, Reason>>() }
        val recent = messages.filter { it.kind == MessageKind.TEXT && it.senderAlias != null }.takeLast(SCAN)
        val fitBonus = if (criterion == Criterion.EXPERIENCE) EXPERIENCE_BONUS else FIT_BONUS
        for (task in tasks) {
            // The person's rule, as the model applied it: kept when it names someone who can take tasks.
            fixed[task]?.takeIf { it in given }?.let { who ->
                given.getValue(who) += task to Reason(Why.RULE)
                continue
            }
            if (criterion == Criterion.EVEN) {
                val pick = active.minWith(
                    compareBy<Activity> {
                        given.getValue(it.member).size
                    }.thenByDescending { it.weight }
                )
                given.getValue(pick.member) += task to Reason(Why.EVEN)
                continue
            }
            val keys = keysOf(task)
            val claim = claimOf(keys, recent)?.takeIf { it.senderAlias in given }
            if (claim != null) {
                given.getValue(claim.senderAlias!!) += task to Reason(Why.CLAIMED, sequence = claim.sequence)
                continue
            }
            val fit = active.associate { a -> a.member to fitOf(keys, a.member, recent) }
            val pick = active.minWith(
                compareBy<Activity> { a ->
                    (given.getValue(a.member).size + 1) / (a.weight * (1 + fitBonus * ln1p(fit.getValue(a.member))))
                }.thenByDescending { it.weight }
            )
            val f = fit.getValue(pick.member)
            given.getValue(pick.member) += task to
                if (f >= MIN_FIT_SHOWN) Reason(Why.TOPIC, count = f) else Reason(Why.ACTIVITY)
        }
        return WorkSplit(
            active.map { a ->
                val own = given.getValue(a.member)
                Assignment(a.member, own.map { it.first }, a, own.map { it.second })
            },
            inactive,
            emptyList()
        )
    }

    /** [split] with [task] moved to [to] (a member already in the split), marked as moved by hand. */
    fun move(split: WorkSplit, task: String, to: Alias): WorkSplit {
        if (split.assignments.none { it.member == to }) return split
        val stripped = split.assignments.map { a ->
            val keep = a.tasks.indices.filter { a.tasks[it] != task }
            a.copy(tasks = keep.map { a.tasks[it] }, reasons = keep.map { a.reasons[it] })
        }
        return split.copy(
            assignments = stripped.map { a ->
                if (a.member == to) a.copy(tasks = a.tasks + task, reasons = a.reasons + Reason(Why.MOVED)) else a
            }
        )
    }

    /**
     * To-dos in the chat ("poster kaun banayega", "we need to book the hall"),
     * oldest first, at most [MAX_FOUND]: the newest ones. For the "Find tasks
     * in chat" button; the person edits the list before sharing.
     */
    fun findTasks(messages: List<AnalysisMessage>): List<String> = messages
        .filter { it.kind == MessageKind.TEXT && it.senderAlias != null }
        .takeLast(SCAN)
        .filter { Cues.TODO.containsMatchIn(it.maskedText.lowercase()) && keysOf(it.maskedText).isNotEmpty() }
        .map { it.maskedText.replace('\n', ' ').trim().trimEnd('?', '!', '.').trim().take(MAX_TASK_CHARS) }
        .distinct()
        .takeLast(MAX_FOUND)

    /** The words that say what a task is about, prepared for matching ([Words.same]). */
    internal fun keysOf(text: String): List<WordKey> = Words.of(text)
        .filterNot { Words.isTag(it) }
        .map { it.lowercase() }
        .filter { it.length >= 3 && it !in GENERIC }
        .distinct()
        .map(Words::key)

    /** The newest promise in [messages] about at least half of [keys] (and at least one). */
    private fun claimOf(keys: List<WordKey>, messages: List<AnalysisMessage>): AnalysisMessage? {
        if (keys.isEmpty()) return null
        val needed = (keys.size + 1) / 2
        return messages.lastOrNull { m ->
            Cues.promises(m.maskedText.lowercase()) && matched(keys, m) >= needed
        }
    }

    /** How many of [member]'s messages mention any of [keys]. */
    private fun fitOf(keys: List<WordKey>, member: Alias, messages: List<AnalysisMessage>): Int {
        if (keys.isEmpty()) return 0
        return messages.count { it.senderAlias == member && matched(keys, it) > 0 }
    }

    private fun matched(keys: List<WordKey>, m: AnalysisMessage): Int {
        val words = Words.of(m.maskedText).filterNot { Words.isTag(it) }.map(Words::key)
        return keys.count { k -> words.any { Words.same(k, it) } }
    }

    private fun ln1p(x: Int): Double = kotlin.math.ln(1.0 + x)
}
