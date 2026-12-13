package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import java.time.LocalDate

/**
 * The feelings Mood can name. Eight is the most a 2-4B model labels
 * consistently; finer sets (Plutchik's 24) made labels random in practice.
 * [valence] says how positive: +2 good, 0 neutral, -2 bad.
 */
enum class Feeling(val label: String, val valence: Int) {
    HAPPY("happy", 2),
    GRATEFUL("grateful", 2),
    EXCITED("excited", 2),
    NEUTRAL("neutral", 0),
    CONFUSED("confused", -1),
    WORRIED("worried", -1),
    SAD("sad", -2),
    ANGRY("angry", -2);

    companion object {
        private val BY_LABEL = entries.associateBy { it.label }

        /** The feeling the model wrote, tolerating case and a few common synonyms. */
        fun of(text: String): Feeling? {
            val t = text.trim().lowercase().trimEnd('.', '!')
            return BY_LABEL[t] ?: when (t) {
                "joy", "joyful", "positive", "amused", "funny", "love", "loving" -> HAPPY
                "thankful", "thanks" -> GRATEFUL
                "excitement", "eager" -> EXCITED
                "anxious", "nervous", "scared", "fear", "stressed", "tense" -> WORRIED
                "sadness", "upset", "disappointed", "hurt" -> SAD
                "anger", "annoyed", "irritated", "frustrated", "negative" -> ANGRY
                "confusion", "unsure" -> CONFUSED
                "none", "calm", "normal", "informative", "factual" -> NEUTRAL
                else -> null
            }
        }
    }
}

/** One message's feeling. [byModel] false: from the word and emoji list only. */
class Labelled(val message: AnalysisMessage, val feeling: Feeling, val strength: Int, val byModel: Boolean) {
    /** -6..+6: valence times strength. */
    val score: Int get() = feeling.valence * strength

    override fun toString(): String = "Labelled(${message.sequence}, $feeling, $strength, byModel=$byModel)"
}

/** Mood of one day: [score] is the average message score, -6..+6. */
data class DayMood(val date: LocalDate, val messages: Int, val score: Double, val top: Feeling)

/** Tone of one member over the period. [top] is their most frequent feeling other than neutral, if any. */
data class MemberMood(val member: Alias, val messages: Int, val score: Double, val top: Feeling)

/**
 * The mood of a period. [checkedByModel] of [labelled] messages were read by
 * the model; the rest were judged from words and emoji alone.
 */
class MoodReport(
    val counts: Map<Feeling, Int>,
    val score: Double,
    val days: List<DayMood>,
    val members: List<MemberMood>,
    val brightest: List<Labelled>,
    val darkest: List<Labelled>,
    val labelled: Int,
    val checkedByModel: Int
) {
    /** The most frequent feeling other than neutral, or neutral when nothing else shows. */
    val top: Feeling get() = counts.filterKeys { it != Feeling.NEUTRAL }.maxByOrNull { it.value }?.key
        ?: Feeling.NEUTRAL

    override fun toString(): String = "MoodReport($labelled labelled, $checkedByModel by model, score=$score)"
}

/**
 * Emotion and sentiment of a chat, in two layers:
 * 1. A word and emoji list ([MoodWords]) labels every message instantly, with
 *    no model: it catches the clear cases ("thanks", "gussa", a crying emoji).
 * 2. The model re-labels the newest messages that matter most (longer or
 *    already emotional ones), in batches, because it understands tone,
 *    sarcasm and Hinglish phrasing the list cannot.
 * Code then adds everything up: per day, per member, and the strongest
 * messages either way. The model never sees or produces totals, so the
 * numbers are exact counts of its labels.
 *
 * Alternative considered: fine-tuning Gemma for emotions. It needs a labelled
 * Hinglish dataset, training off the phone and a new model file; prompting
 * with a fixed label set gets most of the way with none of that.
 */
object Mood {
    /** Messages per model batch: short enough for reliable one-line-per-message output. */
    const val BATCH = 30
    private const val MIN_CHARS = 12
    private const val HIGHLIGHTS = 5

    /** The word-and-emoji label of every text message (neutral when nothing shows). */
    fun byWords(messages: List<AnalysisMessage>): List<Labelled> = messages.filter { it.kind == MessageKind.TEXT }
        .map { m ->
            val hit = MoodWords.feel(m.maskedText)
            Labelled(m, hit?.first ?: Feeling.NEUTRAL, hit?.second ?: 1, byModel = false)
        }

    /**
     * Which messages are worth the model's time, newest first: longer ones and
     * ones the word list already found emotional. "ok", "haan" and a thumbs up are left
     * to the word list.
     */
    fun worthChecking(labels: List<Labelled>): List<Labelled> = labels.asReversed()
        .filter { it.feeling != Feeling.NEUTRAL || it.message.maskedText.trim().length >= MIN_CHARS }

    /**
     * Cuts [messages] into model batches of at most [BATCH] messages and
     * [budget] characters (a few long messages must not overflow the prompt).
     */
    fun batches(messages: List<AnalysisMessage>, budget: Int = ContextPicker.BUDGET): List<ChatContext> {
        val out = ArrayList<ChatContext>()
        var current = ArrayList<AnalysisMessage>()
        var used = 0
        for (m in messages) {
            val cost = ChatContext.cost(m, withTime = false)
            if (current.isNotEmpty() && (current.size >= BATCH || used + cost > budget)) {
                out += ChatContext(current, withTimes = false)
                current = ArrayList()
                used = 0
            }
            current += m
            used += cost
        }
        if (current.isNotEmpty()) out += ChatContext(current, withTimes = false)
        return out
    }

    /** Adds the labels up. [labels] holds at most one label per message. */
    fun report(labels: List<Labelled>): MoodReport {
        val counts = Feeling.entries.associateWith { f -> labels.count { it.feeling == f } }
        val days = labels.groupBy { it.message.dateTime.toLocalDate() }.map { (date, day) ->
            DayMood(date, day.size, day.map { it.score }.average(), topOf(day))
        }.sortedBy { it.date }
        val members = labels.filter { it.message.senderAlias != null }
            .groupBy { it.message.senderAlias!! }
            .map { (alias, own) -> MemberMood(alias, own.size, own.map { it.score }.average(), topOf(own)) }
            .sortedByDescending { it.messages }
        val emotional = labels.filter { it.feeling != Feeling.NEUTRAL }
        return MoodReport(
            counts = counts,
            score = if (labels.isEmpty()) 0.0 else labels.map { it.score }.average(),
            days = days,
            members = members,
            brightest = emotional.filter { it.score > 0 }
                .sortedWith(compareByDescending<Labelled> { it.score }.thenByDescending { it.message.sequence })
                .take(HIGHLIGHTS),
            darkest = emotional.filter { it.score < 0 }
                .sortedWith(compareBy<Labelled> { it.score }.thenByDescending { it.message.sequence })
                .take(HIGHLIGHTS),
            labelled = labels.size,
            checkedByModel = labels.count { it.byModel }
        )
    }

    private fun topOf(labels: List<Labelled>): Feeling = labels.filter { it.feeling != Feeling.NEUTRAL }
        .groupingBy { it.feeling }.eachCount()
        .maxByOrNull { it.value }?.key ?: Feeling.NEUTRAL
}
