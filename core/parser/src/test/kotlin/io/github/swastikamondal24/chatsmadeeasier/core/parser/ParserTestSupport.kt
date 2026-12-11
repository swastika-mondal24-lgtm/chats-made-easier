package io.github.swastikamondal24.chatsmadeeasier.core.parser

import io.github.swastikamondal24.chatsmadeeasier.core.model.DateOrder
import io.github.swastikamondal24.chatsmadeeasier.core.model.RawMessage
import java.io.File
import java.io.StringReader

/** Shared helpers for the parser tests. */
object ParserTestSupport {
    /** Set by core/parser/build.gradle.kts so tests find testing/fixtures from any working directory. */
    val chatsDir: File = File(
        requireNotNull(System.getProperty("fixturesDir")) { "fixturesDir system property not set" },
        "chats"
    )

    data class Result(val outcome: ParseOutcome, val messages: List<RawMessage>)

    fun parseText(text: String, override: DateOrder? = null): Result {
        val messages = ArrayList<RawMessage>()
        val outcome = WhatsAppParser.parse({ StringReader(text) }, { messages.add(it) }, override)
        return Result(outcome, messages)
    }

    fun parseFixture(name: String, override: DateOrder? = null): Result {
        val file = File(chatsDir, name)
        val messages = ArrayList<RawMessage>()
        val outcome = WhatsAppParser.parse({ file.reader(Charsets.UTF_8) }, { messages.add(it) }, override)
        return Result(outcome, messages)
    }

    /** One row of a `.expected.tsv` file, in the same column order. */
    fun toRow(m: RawMessage): List<String> = listOf(
        m.sequence.toString(),
        m.dateTime.toString(),
        m.precision.name,
        m.sender ?: "-",
        m.kind.name,
        m.parseStatus.name,
        "${m.sourceLines.first}..${m.sourceLines.last}",
        escape(m.text)
    )

    fun readExpected(file: File): List<List<String>> = file.readLines(Charsets.UTF_8)
        .filter { it.isNotEmpty() && !it.startsWith("#") }
        .map { line ->
            val cols = line.split('\t')
            // Normalise the timestamp column so "21:07" and "21:07:00" compare equal.
            cols.toMutableList().also { it[1] = java.time.LocalDateTime.parse(it[1]).toString() }
        }

    private fun escape(s: String) = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")
}
