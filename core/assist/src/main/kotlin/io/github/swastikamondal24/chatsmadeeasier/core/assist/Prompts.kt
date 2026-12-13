package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias

/**
 * Every prompt the app sends to the model, in one file, so they can be read,
 * reviewed and tested together.
 *
 * What makes a 2-4B model answer well (step 13b, after the first S24+ run):
 * - Say the task first, then the chat, then the rules, then the question again
 *   last: small models weigh the end of the prompt most.
 * - Show one short worked example of the output format. Small models copy an
 *   example far more reliably than they follow a description of it.
 * - Instructions in English even for Hindi chats (small models follow English
 *   best); the answer language is stated separately, with an example.
 * - Line formats ("[3] | text"), never JSON: a broken line costs one line.
 * - "Use only these messages", "the latest message wins" and message numbers,
 *   so the app shows where each claim came from and drops invented ones.
 * - Nothing here contains a real name, number or original text: callers pass
 *   masked text and tags only (ADR 0014, ADR 0019).
 */
object Prompts {
    private const val HOW_TO_READ =
        "Each chat line is: [number] time sender: message. Lines starting with ## give the date. " +
            "People are hidden as tags like PERSON_2; phone numbers, links and emails as tags like PHONE_1 or " +
            "URL_3. Copy tags exactly, like PERSON_2, and never guess who they are. A shared file shows as " +
            "<file: name>; <media_omitted> is a photo, video or file that was not exported. The chat may mix " +
            "English, Hindi and Hinglish (Hindi written in English letters)."

    fun ask(context: ChatContext, question: String, language: Language): String {
        val q = question.trim()
        return "Answer a question about this WhatsApp group chat.\n" +
            "Question: " + q + "\n\n" +
            HOW_TO_READ + "\n\n" +
            "Chat:\n" + context.text + "\n\n" +
            "Rules:\n" +
            "- Use only the chat above. If it does not contain the answer, say that the chat does not say.\n" +
            "- If plans changed, the latest message wins.\n" +
            "- Answer in 1 to 4 short sentences of plain text. No headings, no lists unless asked.\n" +
            "- After each fact, write the number of the message it comes from in brackets, like [12].\n" +
            "- If asked for links or files, list every one that fits: its tag (like URL_3) or file name, " +
            "then the message number.\n" +
            "- " + language.instruction + "\n\n" +
            "Question: " + q + "\n" +
            "Answer:"
    }

    /**
     * A question about people, answered from evidence the app already
     * counted ([People]): per-person counts, then the strongest messages. The
     * model judges and explains; it does not search.
     */
    fun people(ranking: PeopleRanking, evidence: ChatContext, question: String, language: Language): String {
        val q = question.trim()
        val topic = ranking.question.topic.takeIf { it.isNotBlank() }?.let { " about \"$it\"" }.orEmpty()
        val counts = ranking.standings.joinToString("\n") { s ->
            "- " + s.member.value + " (" + s.messages + " messages" + topic + "): " + People.summary(s)
        }
        return "Answer a question about the people in this WhatsApp group chat.\n" +
            "Question: " + q + "\n\n" +
            "The app has already read every message" + topic + " and counted signs for each person:\n" +
            counts + "\n\n" +
            HOW_TO_READ + "\n\n" +
            "The strongest examples:\n" + evidence.text + "\n\n" +
            "Rules:\n" +
            "- Judge only from the counts and examples above. The counts cover the whole chat; the examples are " +
            "a sample.\n" +
            "- Name the best answer first, then up to two others, each with a short reason and the message " +
            "numbers in brackets, like [3].\n" +
            "- If the signs are few or close, say the chat does not show a clear answer.\n" +
            "- Be fair: describe what people wrote, not what they are. No insults.\n" +
            "- 2 to 5 short sentences of plain text.\n" +
            "- " + language.instruction + "\n\n" +
            "Question: " + q + "\n" +
            "Answer:"
    }

    fun decisions(chunk: ChatContext): String = "Find the decisions in this WhatsApp group chat.\n" +
        "A decision is something the group settled: a plan agreed, a date or time fixed, who will do which " +
        "task, money settled, something cancelled or changed. A suggestion counts only when someone agreed " +
        "to it (for example \"ok\", \"done\", \"haan\", \"theek hai\", \"pakka\", \"chalo\", a thumbs up). " +
        "Skip questions, jokes, greetings and ideas nobody agreed to.\n" +
        HOW_TO_READ + "\n\n" +
        "Example chat:\n" +
        "[1] 10:02 PERSON_1: kal 5 baje library mein milte hai?\n" +
        "[2] 10:03 PERSON_2: done\n" +
        "[3] 10:05 PERSON_3: koi movie dekhega?\n" +
        "[4] 10:09 PERSON_1: slides PERSON_3 banayega\n" +
        "[5] 10:10 PERSON_3: ok main bana dunga\n" +
        "Example output:\n" +
        "[2] | Meet at the library tomorrow at 5 pm.\n" +
        "[5] | PERSON_3 will make the slides.\n\n" +
        "Chat:\n" + chunk.text + "\n\n" +
        "Write one decision per line as: [number] | the decision in one short English sentence. " +
        "The number is the message that settled it. If there are no decisions, write only NONE.\n" +
        "Output:"

    /** [me]: who the person is in the chat, when they said so; the replies are written as them. */
    fun replies(context: ChatContext, intent: String, me: Alias?, language: Language): String {
        val who = me?.let { it.value + " (the person using this app)" } ?: "the person using this app"
        val last = context.messages.lastOrNull { it.senderAlias != null && it.senderAlias != me }
        val replyTo = last?.let { m ->
            val n = context.messages.indexOf(m) + 1
            "The newest message from someone else is [" + n + "] " + m.senderAlias?.value + ": " +
                ChatContext.line(n, m, withTime = false).substringAfter(": ") + "\n"
        }.orEmpty()
        val wants = intent.trim().takeIf { it.isNotEmpty() }?.let { "The reply must say or do this: $it\n" }.orEmpty()
        return "Write WhatsApp replies for $who in this group chat.\n" +
            HOW_TO_READ + "\n\n" +
            "Chat (newest at the bottom):\n" + context.text + "\n\n" +
            replyTo + wants +
            "Write 3 different replies they could send now. Each reply: one or two short sentences, in the " +
            "chat's own style and tone, as a real group member would write. No explanations, no quotes.\n" +
            language.instruction + "\n" +
            "Write only the replies, numbered:\n1. ...\n2. ...\n3. ...\n" +
            "Replies:"
    }

    /**
     * [dates]: the dates the app already worked out in code ([Dates]), as
     * "[n] = Thu 19 Mar 2026 17:00", so the model copies real dates instead of
     * doing weekday arithmetic.
     */
    fun timetable(
        context: ChatContext,
        request: String,
        language: Language,
        dates: List<String> = emptyList()
    ): String {
        val known = if (dates.isEmpty()) {
            ""
        } else {
            "Dates already worked out from the chat (message number = date):\n" + dates.joinToString("\n") + "\n\n"
        }
        return "Make a timetable for this request: " + request.trim() + "\n" +
            "Use the dates, times, deadlines and plans in the WhatsApp chat below. When a row is your own " +
            "suggestion rather than something the chat says, end its what cell with (suggested). If a plan " +
            "changed, use only the latest version.\n" +
            HOW_TO_READ + "\n\n" +
            "Example output:\n" +
            "Thu 19 Mar | 16:00 | Meet in the library | everyone | [4]\n" +
            "Fri 20 Mar | before 17:00 | Submit the report | PERSON_2 | [7]\n" +
            "Sat 21 Mar | 10:00 | Revise chapter 3 (suggested) | - | -\n\n" +
            "Chat:\n" + context.text + "\n\n" +
            known +
            "Write one row per line, earliest first, at most 20 rows, as: day and date | time | what | who | " +
            "[message number]. Copy dates from the list above when there is one. Use - for a cell you do not " +
            "know. Write nothing else. " + language.instruction + "\n" +
            "Output:"
    }

    /**
     * Step 13e: break one task the person typed into subtasks. With a [rule]
     * from the person ("design work to PERSON_3"), the model also names who
     * does each subtask, from [members] only; otherwise code shares them out.
     * [context]: chat messages about the task, so the subtasks fit the group's plans.
     */
    fun subtasks(
        goal: String,
        rule: String,
        members: List<Activity>,
        context: ChatContext,
        language: Language
    ): String {
        val withRule = rule.isNotBlank()
        val people = members.joinToString("\n") { a ->
            "- " + a.member.value + ": " + a.messages + " messages on " + a.activeDays + " days"
        }
        val chat = if (context.isEmpty) "" else "What the chat says about it:\n" + context.text + "\n\n"
        val format = if (withRule) {
            "Write one subtask per line as: subtask | PERSON_n. Follow this rule from the user when choosing " +
                "people: " + rule.trim() + "\nUse only these people:\n" + people + "\n"
        } else {
            "Write one subtask per line, numbered. Do not name people: the app shares them out.\n"
        }
        val example = if (withRule) {
            "1. Book the hall | PERSON_2\n2. Design the invitation | PERSON_3\n"
        } else {
            "1. Book the hall\n2. Design the invitation\n"
        }
        return "Break this group task into clear subtasks that different people can each do: " + goal.trim() +
            "\n\n" + HOW_TO_READ + "\n\n" + chat +
            "Rules:\n" +
            "- 3 to 8 subtasks, each one short, concrete action (a verb first), small enough for one person.\n" +
            "- Cover the whole task; no overlaps; keep tags like PERSON_2 exactly as written.\n" +
            "- " + format +
            "- " + language.instruction + "\n\n" +
            "Example output:\n" + example + "\n" +
            "Task: " + goal.trim() + "\n" +
            "Subtasks:"
    }

    /** A message announcing a work split that the app already computed (the model only words it). */
    fun announce(split: WorkSplit, language: Language): String {
        val lines = split.assignments.filter { it.tasks.isNotEmpty() }.joinToString("\n") { a ->
            a.member.value + ": " + a.tasks.joinToString("; ")
        }
        return "Write one short, friendly WhatsApp message to a group that shares out this work. " +
            "Keep every task and every tag (like PERSON_2) exactly as given, one line per person, and add " +
            "nothing else.\n" + language.instruction + "\n\n" +
            "Work:\n" + lines + "\n\n" +
            "Message:"
    }

    /** Feelings for a batch of messages; see [Mood]. */
    fun mood(batch: ChatContext): String = "Label the feeling of each WhatsApp message below.\n" +
        "Feelings: " + Feeling.entries.joinToString(", ") { it.label } + ".\n" +
        "Strength: 1 mild, 2 clear, 3 strong.\n" +
        "Messages may be English, Hindi or Hinglish. Judge the meaning, the emoji and the tone: sarcasm " +
        "counts as the feeling it really shows. Plain facts and logistics are neutral. People are tags like " +
        "PERSON_2.\n\n" +
        "Example messages:\n" +
        "[1] PERSON_1: yaar kal ka exam bahut tough tha\n" +
        "[2] PERSON_2: thanks bro, you saved me!\n" +
        "[3] PERSON_3: ok 5 baje\n" +
        "[4] PERSON_1: kab se bol raha hu, koi sunta hi nahi\n" +
        "Example output:\n" +
        "[1] | sad | 2\n" +
        "[2] | grateful | 3\n" +
        "[3] | neutral | 1\n" +
        "[4] | angry | 2\n\n" +
        "Messages:\n" + batch.text + "\n\n" +
        "Write one line per message, in order, as: [number] | feeling | strength. Use only the feelings " +
        "listed.\n" +
        "Output:"

    /** The text of [m] as the model sees it, for tests. */
    internal fun shown(m: AnalysisMessage): String = ChatContext.line(1, m, withTime = false)
}
