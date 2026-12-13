package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import java.time.Duration

/** What a question about people asks: who is the most (or least) of this. */
enum class Trait {
    RESPONSIBLE,
    LEADING,
    RUDE,
    HELPFUL,
    FUNNY,
    ACTIVE,

    /** "Who is most involved in the fest?": a topic, no named trait. */
    INVOLVED
}

/** One kind of evidence the app counts in a message. */
enum class Signal {
    PROMISE,
    DONE,
    MISSED,
    FOLLOW_UP,
    PROPOSE,
    ASSIGN,
    STARTED,
    ANSWERED,
    SHARED,
    THANKED,
    OFFER,
    LAUGHED,
    RUDE,
    DISMISS,
    SHOUT,
    ANGRY,
    ON_TOPIC
}

/**
 * A question about people: [trait], most or [least], about [topic] (blank:
 * the whole chat), among [among] (empty: everyone). Built by [People.question].
 */
data class PeopleQuestion(val trait: Trait, val least: Boolean, val topic: String, val among: Set<Alias>)

/** One message that counts as evidence, and what it shows. */
class Evidence(val message: AnalysisMessage, val signal: Signal) {
    override fun toString(): String = "Evidence(${message.sequence}, $signal)"
}

/**
 * One person's place in the ranking: [score] from the counted [counts]
 * ([People.weights]), [messages] they wrote in the part of the chat read, and
 * the strongest [evidence] (at most [People.EVIDENCE_PER_PERSON]).
 */
class Standing(
    val member: Alias,
    val score: Double,
    val counts: Map<Signal, Int>,
    val messages: Int,
    val evidence: List<Evidence>
) {
    override fun toString(): String = "Standing(${member.value}, score=$score, $counts)"
}

/** The ranking behind a people answer, best first (for a "least" question: least first). */
class PeopleRanking(val question: PeopleQuestion, val standings: List<Standing>, val topicMessages: Int)

/**
 * Questions about people ("who is most responsible", "who is leading on
 * merchandise", "who is rude"), answered from counted evidence.
 *
 * Why not plain retrieval: such a question has no keyword to search for.
 * "Responsible" never appears in the messages that show it ("main kar dungi",
 * "bhej diya", "kab tak?"), so keyword search found the wrong messages and a
 * 2-4B model could only quote them. So the work is split:
 * 1. Code reads the question: the trait, most or least, a topic, and any
 *    members it names ("PERSON_2 or PERSON_3"). [question]
 * 2. Code reads EVERY message in the period for cues ([Cues]): promises,
 *    things done, reminders, plans, jobs given out, answers to others'
 *    questions, thanks and laughs received, insults. With a topic, only the
 *    conversation around it counts. Exact counts, any chat length, no model.
 * 3. Each trait weighs the cues ([weights]); people are ranked; the strongest
 *    few messages per person are kept as evidence. [rank]
 * 4. The model reads only that: the counts and about 12 evidence messages, and
 *    writes the judgement with reasons and message numbers ([Prompts.people]).
 *    A small model is good at "read these and explain", bad at "find the
 *    pattern in 2,000 messages", so it gets the first job only.
 * The ranking and evidence are shown either way, so the person can check the
 * judgement, and they work with no model at all.
 *
 * Limits, said on screen: cues miss sarcasm, inside jokes and things done
 * outside the chat; a quiet member may simply do their work offline.
 */
object People {
    const val EVIDENCE_PER_PERSON = 3
    const val SHOWN = 5

    /** People whose evidence the model reads. */
    const val READ_BY_MODEL = 4

    /** A "least" ranking only includes people who wrote at least this much: silence is not evidence. */
    private const val MIN_MESSAGES_FOR_LEAST = 5
    private val REPLY_WINDOW: Duration = Duration.ofMinutes(60)
    private val NEW_THREAD_GAP: Duration = Duration.ofHours(6)

    /** Messages after a topic message that still belong to it ("ok main kar dunga" answering "poster kaun banayega"). */
    private const val FOLLOWING = 2
    private const val SHORT_REACTION = 40

    /** How much each cue counts for each trait. Negative: counts against. */
    val weights: Map<Trait, Map<Signal, Double>> = mapOf(
        Trait.RESPONSIBLE to mapOf(
            Signal.DONE to 2.0,
            Signal.PROMISE to 1.0,
            Signal.SHARED to 1.0,
            Signal.THANKED to 1.0,
            Signal.FOLLOW_UP to 0.5,
            Signal.ANSWERED to 0.5,
            Signal.MISSED to -1.5
        ),
        Trait.LEADING to mapOf(
            Signal.ASSIGN to 3.0,
            Signal.PROPOSE to 2.0,
            Signal.FOLLOW_UP to 2.0,
            Signal.STARTED to 2.0,
            Signal.PROMISE to 1.0,
            Signal.DONE to 1.0,
            Signal.SHARED to 0.5,
            Signal.ON_TOPIC to 0.5
        ),
        Trait.RUDE to mapOf(
            Signal.RUDE to 3.0,
            Signal.DISMISS to 2.0,
            Signal.SHOUT to 1.5,
            Signal.ANGRY to 1.0
        ),
        Trait.HELPFUL to mapOf(
            Signal.THANKED to 2.0,
            Signal.OFFER to 2.0,
            Signal.ANSWERED to 1.5,
            Signal.SHARED to 1.0,
            Signal.PROMISE to 0.5
        ),
        Trait.FUNNY to mapOf(Signal.LAUGHED to 2.0),
        Trait.ACTIVE to mapOf(Signal.ON_TOPIC to 1.0),
        Trait.INVOLVED to mapOf(
            Signal.ON_TOPIC to 1.0,
            Signal.PROPOSE to 1.0,
            Signal.ASSIGN to 1.0,
            Signal.PROMISE to 1.0,
            Signal.DONE to 1.0,
            Signal.FOLLOW_UP to 1.0
        )
    )

    // ---- 1. Reading the question ----

    private val WHO = setOf(
        "who", "whom", "whose", "which", "kaun", "kon", "kisne", "kisko", "kiska", "kiski", "kiske", "rank",
        "ranking", "compare", "\u0915\u094C\u0928", "\u0915\u093F\u0938\u0928\u0947", "\u0915\u093F\u0938\u0915\u093E"
    )
    private val MOST =
        setOf("most", "more", "sabse", "zyada", "jyada", "best", "top", "biggest", "\u0938\u092C\u0938\u0947")
    private val LEAST = setOf("least", "less", "kam", "lowest", "worst")

    /** Trait words; the second value: true when the word itself means "least" (lazy = least responsible). */
    private val TRAIT_WORDS: Map<String, Pair<Trait, Boolean>> = buildMap {
        fun add(trait: Trait, least: Boolean, words: String) = words.split(' ').forEach { put(it, trait to least) }
        add(
            Trait.RESPONSIBLE,
            false,
            "responsible reliable dependable serious sincere hardworking committed accountable punctual trustworthy " +
                "zimmedar zimmedaar jimmedar jimmedaar zimmewar mehnati"
        )
        add(Trait.RESPONSIBLE, true, "irresponsible lazy laziest careless unreliable kaamchor kamchor aalsi alsi")
        add(
            Trait.LEADING,
            false,
            "lead leads leading leader leadership incharge charge organising organizing organiser organizer " +
                "managing manager manages handling handles coordinating coordinator coordinates head heading " +
                "owner sambhal sambhalta sambhalti"
        )
        add(
            Trait.RUDE,
            false,
            "rude rudest mean toxic arrogant aggressive insulting disrespectful badtameez badtamiz abusive harsh " +
                "rough bully attitude gussa gusse gussail angry"
        )
        add(Trait.RUDE, true, "polite politest respectful decent sweet")
        add(
            Trait.HELPFUL,
            false,
            "helpful helps helping help supportive support kind kindest madad nice caring"
        )
        add(
            Trait.FUNNY,
            false,
            "funny funniest jokes joker humour humor humorous mazaak mazak mazakiya comedian hilarious"
        )
        add(Trait.ACTIVE, false, "active talkative chatty talks texts messages online")
        add(Trait.ACTIVE, true, "quiet quietest silent inactive")
    }

    /** Words of a people question that are not its topic. */
    private val NOT_TOPIC = setOf(
        "person", "people", "member", "members", "one", "guy", "girl", "group", "taking", "take", "takes", "doing",
        "does", "do", "is", "are", "the", "on", "of", "in", "for", "about", "with", "us", "here", "this", "chat",
        "really", "actually", "always", "ka", "ki", "ke", "me", "mein", "hai", "h", "kar", "raha", "rahi", "rahe",
        "karta", "karti", "most", "least", "sabse"
    )

    /**
     * The people question in [text] (already passed through [Names.toTags]),
     * or null when it is not one. A trait word is needed, so a plain "who is
     * coming tomorrow?" stays an ordinary question with ordinary search.
     * "Who talks most about the fest?" counts too, as [Trait.INVOLVED].
     */
    fun question(text: String): PeopleQuestion? {
        val words = Words.of(text)
        val lower = words.map { it.lowercase() }
        val asksWho = lower.any { it in WHO }
        val joined = " " + lower.joinToString(" ") + " "
        var trait: Trait? = null
        var least = false
        // Two-word phrases first ("in charge", "take the lead" are covered by single words).
        if (" sambhal " in joined || " dekh raha " in joined || " dekh rahi " in joined ||
            " looking after " in joined
        ) {
            trait = Trait.LEADING
        }
        for (w in lower) {
            val hit = TRAIT_WORDS[w] ?: continue
            if (trait == null || trait == Trait.ACTIVE) {
                trait = hit.first
                least = hit.second
            }
        }
        if (lower.any { it in LEAST }) least = !least // "least lazy" is most responsible
        val among = words.filter { Words.isTag(it) && it.startsWith("PERSON_") }.map(::Alias).toSet()
        val comparing = among.size >= 2 && (lower.contains("or") || lower.contains("ya") || lower.contains("vs"))
        if (!asksWho && !comparing && lower.none { it in MOST || it in LEAST }) return null
        val topic = ContextPicker.terms(
            words.filterNot { w ->
                val l = w.lowercase()
                l in WHO || l in MOST || l in LEAST || l in TRAIT_WORDS || l in NOT_TOPIC || Words.isTag(w)
            }.joinToString(" ")
        ).joinToString(" ")
        val resolved = when {
            // "Who talks most about the trip": activity on a topic is involvement in it.
            trait == Trait.ACTIVE && topic.isNotBlank() -> Trait.INVOLVED

            trait != null -> trait

            // "Who talks most about the fest?", "sabse zyada kaun bolta hai trip ke baare mein?"
            asksWho && topic.isNotBlank() && lower.any { it in MOST || it in LEAST } -> Trait.INVOLVED

            asksWho && lower.any { it in MOST } && lower.any { it in ACTIVE_HINTS } -> Trait.ACTIVE

            else -> return null
        }
        return PeopleQuestion(resolved, least, topic, among)
    }

    private val ACTIVE_HINTS =
        setOf("talks", "talk", "bolta", "bolti", "message", "messages", "texts", "likhta", "likhti")

    // ---- 2 and 3. Counting cues and ranking ----

    /**
     * Ranks members of [messages] for [question]. Every message is read; with
     * a topic, only the conversation around it ([FOLLOWING] messages after each
     * topic message) counts.
     */
    fun rank(messages: List<AnalysisMessage>, question: PeopleQuestion): PeopleRanking {
        val weights = weights.getValue(question.trait)
        val matcher = question.topic.takeIf { it.isNotBlank() }?.let { ContextPicker.topicMatcher(it) }
        val onTopic = BooleanArray(messages.size) { matcher == null || matcher(messages[it]) }
        val inScope = BooleanArray(messages.size)
        for (i in messages.indices) {
            if (!onTopic[i]) continue
            for (j in i..minOf(messages.lastIndex, i + if (matcher == null) 0 else FOLLOWING)) inScope[j] = true
        }

        val hits = HashMap<Alias, MutableList<Evidence>>()
        val written = HashMap<Alias, Int>()
        var lastTopicAt: AnalysisMessage? = null
        for (i in messages.indices) {
            if (!inScope[i]) continue
            val m = messages[i]
            val sender = m.senderAlias
            if (sender != null && m.kind.countsAsContribution) written.merge(sender, 1, Int::plus)
            for ((who, signal) in cues(messages, i)) hits.getOrPut(who) { ArrayList() } += Evidence(m, signal)
            if (matcher != null && onTopic[i] && sender != null) {
                hits.getOrPut(sender) { ArrayList() } += Evidence(m, Signal.ON_TOPIC)
                val previous = lastTopicAt
                if (previous == null || Duration.between(previous.dateTime, m.dateTime) > NEW_THREAD_GAP) {
                    hits.getValue(sender) += Evidence(m, Signal.STARTED)
                }
                lastTopicAt = m
            } else if (matcher == null && sender != null && m.kind.countsAsContribution) {
                // No topic: every message is "on topic" (used by ACTIVE).
                if (question.trait ==
                    Trait.ACTIVE
                ) {
                    hits.getOrPut(sender) { ArrayList() } += Evidence(m, Signal.ON_TOPIC)
                }
            }
        }

        val members = (written.keys + hits.keys).filter { question.among.isEmpty() || it in question.among }.toSet()
        val standings = members.map { member ->
            val own = hits[member].orEmpty().filter { it.signal in weights }
            val counts = own.groupingBy { it.signal }.eachCount()
            val score = counts.entries.sumOf { (signal, n) -> weights.getValue(signal) * n }
            val evidence = own.filter { it.signal != Signal.ON_TOPIC || question.trait == Trait.INVOLVED }
                .sortedWith(
                    compareByDescending<Evidence> { kotlin.math.abs(weights.getValue(it.signal)) }
                        .thenByDescending { it.message.sequence }
                )
                .distinctBy { it.message.sequence }
                .take(EVIDENCE_PER_PERSON)
            Standing(member, score, counts, written[member] ?: 0, evidence)
        }
        val ordered = if (question.least) {
            standings.filter {
                it.messages >= MIN_MESSAGES_FOR_LEAST || question.among.isNotEmpty() || question.trait == Trait.ACTIVE
            }
                .sortedWith(compareBy<Standing> { it.score }.thenByDescending { it.messages })
        } else {
            standings.filter { it.score > 0 || question.among.isNotEmpty() }
                .sortedWith(compareByDescending<Standing> { it.score }.thenBy { it.messages })
        }
        return PeopleRanking(question, ordered.take(SHOWN), onTopic.count { it })
    }

    /**
     * The cues in message [i], and who each one counts for. Most count for the
     * sender; thanks and laughs count for the person thanked or laughed at
     * (a tag in the message, or the previous speaker).
     */
    internal fun cues(messages: List<AnalysisMessage>, i: Int): List<Pair<Alias, Signal>> {
        val m = messages[i]
        val sender = m.senderAlias ?: return emptyList()
        val out = ArrayList<Pair<Alias, Signal>>()
        if (m.kind == MessageKind.MEDIA_OMITTED) {
            out += sender to Signal.SHARED
            return out
        }
        if (m.kind != MessageKind.TEXT) return out
        val original = m.maskedText
        val lower = original.lowercase()
        if (Cues.promises(lower)) out += sender to Signal.PROMISE
        if (Cues.finished(lower)) out += sender to Signal.DONE
        if (Cues.MISSED.containsMatchIn(lower)) out += sender to Signal.MISSED
        val question = Cues.isQuestion(lower)
        if (Cues.FOLLOW_UP.containsMatchIn(lower) || (question && TAGGED.containsMatchIn(original))) {
            out += sender to Signal.FOLLOW_UP
        }
        if (Cues.PROPOSE.containsMatchIn(lower)) out += sender to Signal.PROPOSE
        if (Cues.assigns(original, lower)) out += sender to Signal.ASSIGN
        if (Cues.OFFER.containsMatchIn(lower)) out += sender to Signal.OFFER
        if (original.contains("URL_")) out += sender to Signal.SHARED
        if (Cues.RUDE.containsMatchIn(lower)) out += sender to Signal.RUDE
        if (Cues.DISMISS.containsMatchIn(lower)) out += sender to Signal.DISMISS
        if (Cues.shouts(original)) out += sender to Signal.SHOUT
        if (MoodWords.feel(original)?.first == Feeling.ANGRY) out += sender to Signal.ANGRY

        val previous = (i - 1 downTo maxOf(0, i - 3)).asSequence().map { messages[it] }
            .firstOrNull { it.senderAlias != null && it.senderAlias != sender }
        val recent = previous != null && Duration.between(previous.dateTime, m.dateTime) <= REPLY_WINDOW
        // An answer: right after someone else's question, and not a question itself.
        if (recent && !question && previous.kind == MessageKind.TEXT &&
            Cues.isQuestion(previous.maskedText.lowercase()) && lower.trim().length > 1
        ) {
            out += sender to Signal.ANSWERED
        }
        val tagged = TAGGED.findAll(original).map { Alias(it.value) }.filter { it != sender }.toSet()
        if (Cues.THANKS.containsMatchIn(lower) || original.contains(PRAYING_HANDS)) {
            val thanked = tagged.ifEmpty { setOfNotNull(previous?.senderAlias?.takeIf { recent }) }
            thanked.forEach { out += it to Signal.THANKED }
        }
        if (Cues.LAUGH.containsMatchIn(lower) && lower.length <= SHORT_REACTION) {
            val laughedAt = tagged.ifEmpty { setOfNotNull(previous?.senderAlias?.takeIf { recent }) }
            laughedAt.forEach { out += it to Signal.LAUGHED }
        }
        return out
    }

    private val TAGGED = Regex("PERSON_[1-9][0-9]{0,5}")
    private const val PRAYING_HANDS = "\uD83D\uDE4F"

    /** The evidence messages the model reads, oldest first, for numbering. */
    fun evidenceContext(ranking: PeopleRanking): ChatContext = ChatContext(
        ranking.standings.take(READ_BY_MODEL)
            .flatMap { s -> s.evidence.map { it.message } }
            .distinctBy { it.sequence }
            .sortedBy { it.sequence }
    )

    /** "6 promises, 5 done, 1 missed" in English for the prompt (the screen words them itself). */
    fun summary(standing: Standing): String = standing.counts.entries
        .filter { it.key != Signal.STARTED || standing.counts.size > 1 }
        .sortedByDescending { it.value }
        .joinToString(", ") { (signal, n) -> "$n " + PROMPT_WORDS.getValue(signal) }
        .ifEmpty { "no signs" }

    private val PROMPT_WORDS: Map<Signal, String> = mapOf(
        Signal.PROMISE to "promises to do something",
        Signal.DONE to "reports of work done",
        Signal.MISSED to "sorry or could not",
        Signal.FOLLOW_UP to "reminders or follow-ups",
        Signal.PROPOSE to "plans proposed",
        Signal.ASSIGN to "jobs given to others",
        Signal.STARTED to "times started the topic",
        Signal.ANSWERED to "answers to others' questions",
        Signal.SHARED to "files or links shared",
        Signal.THANKED to "times thanked by others",
        Signal.OFFER to "offers to help",
        Signal.LAUGHED to "times others laughed at their message",
        Signal.RUDE to "insults or swearing",
        Signal.DISMISS to "dismissive replies",
        Signal.SHOUT to "messages in capitals",
        Signal.ANGRY to "angry messages",
        Signal.ON_TOPIC to "messages on the topic"
    )
}
