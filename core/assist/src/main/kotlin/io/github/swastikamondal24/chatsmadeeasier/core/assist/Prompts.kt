package io.github.swastikamondal24.chatsmadeeasier.core.assist

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias

/**
 * Every prompt the app sends to the model, in one file, so they can be read,
 * reviewed and tested together.
 *
 * Choices that apply to all of them:
 * - Instructions are in English even for Hindi chats: small models follow
 *   English instructions best, and are told separately which language to answer in.
 * - Output formats are line based ("[3] | text", "1. text") rather than JSON:
 *   a 2-4B model breaks JSON often, while a broken line costs only that line.
 * - Every prompt says "use only these messages" and asks for message numbers,
 *   so the app can show where each claim came from and drop invented ones.
 * - Nothing here contains a real name, number or original text: callers pass
 *   masked text and tags only (ADR 0014, ADR 0019).
 */
object Prompts {
    private const val RULES =
        "You are helping someone with their WhatsApp group chat.\n" +
            "People in the chat are hidden as tags like PERSON_2. Phone numbers, emails and links are hidden as " +
            "tags like PHONE_1 or URL_3. Write tags exactly as they appear and never guess who a tag is.\n" +
            "The chat may be in English, Hindi or Hinglish (Hindi in English letters). You understand all three.\n"

    fun ask(context: ChatContext, question: String, language: Language): String = RULES +
        "Answer the question using only the messages below. If they do not contain the answer, " +
        "say that the chat does not say.\n" +
        "After each fact, cite the message numbers in square brackets, like [4] or [4][7].\n" +
        "Be brief: at most 6 sentences or bullet points.\n" +
        language.instruction + "\n\n" +
        "Messages:\n" + context.text + "\n\n" +
        "Question: " + question.trim()

    fun decisions(chunk: ChatContext): String = RULES +
        "List every decision the group made in the messages below: plans agreed, dates or times fixed, " +
        "who will do what, money settled, things cancelled or changed. Skip open questions, suggestions " +
        "nobody agreed to, and small talk.\n" +
        "Write one decision per line, exactly like this:\n" +
        "[number] | the decision in one short English sentence\n" +
        "where number is the message where it was decided or confirmed.\n" +
        "If there are no decisions, write only: NONE\n\n" +
        "Messages:\n" + chunk.text

    /** [me]: who the person is in the chat, when they said so; the replies are written as them. */
    fun replies(context: ChatContext, intent: String, me: Alias?, language: Language): String {
        val who = me?.let { "${it.value} (the person using this app)" } ?: "the person using this app"
        val wants = intent.trim().takeIf { it.isNotEmpty() }?.let { "The reply should say or do this: $it\n" }.orEmpty()
        return RULES +
            "Below are the latest messages. Write 3 different short replies that $who could send next.\n" +
            wants +
            "Match the chat's tone. Each reply at most 2 sentences. Do not add names that are not tags.\n" +
            language.instruction + "\n" +
            "Write only the replies, numbered:\n1. ...\n2. ...\n3. ...\n\n" +
            "Messages:\n" + context.text
    }

    fun timetable(context: ChatContext, request: String, language: Language): String = RULES +
        "Make a timetable for this request: " + request.trim() + "\n" +
        "Use the dates, times, deadlines and plans in the messages below. If a row is your suggestion " +
        "rather than something the chat says, end its last cell with (suggested).\n" +
        "Write one row per line, earliest first, at most 20 rows, exactly like this:\n" +
        "day or date | time | what | who\n" +
        "Use - for a cell you do not know. Write nothing else. " + language.instruction + "\n\n" +
        "Messages:\n" + context.text

    /** A message announcing a work split that the app already computed (the model only words it). */
    fun announce(split: WorkSplit, language: Language): String {
        val lines = split.assignments.filter { it.tasks.isNotEmpty() }.joinToString("\n") { a ->
            a.member.value + ": " + a.tasks.joinToString("; ")
        }
        return RULES +
            "Write one friendly WhatsApp message to the group that shares out this work. Keep every task and " +
            "every tag exactly as given, one line per person, and nothing else added.\n" +
            language.instruction + "\n\n" +
            "Work:\n" + lines
    }
}
