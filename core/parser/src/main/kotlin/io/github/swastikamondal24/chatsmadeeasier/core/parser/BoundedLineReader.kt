package io.github.swastikamondal24.chatsmadeeasier.core.parser

import java.io.Reader

/**
 * Reads text line by line, like `BufferedReader.readLine`, with two differences
 * that matter for untrusted input:
 *
 * 1. A line longer than [maxLineChars] is cut short and the rest of it is
 *    skipped, so one enormous line cannot exhaust memory. `readLine` would try
 *    to hold the whole line, however large.
 * 2. It reports whether each line was cut ([Line.truncated]).
 *
 * It accepts "\n", "\r\n" and "\r" as line endings, and drops a UTF-8
 * byte-order mark (U+FEFF) at the very start of the text.
 */
internal class BoundedLineReader(private val reader: Reader, private val maxLineChars: Int) {
    data class Line(val text: String, val truncated: Boolean)

    private val buffer = CharArray(8192)
    private var bufferLength = 0
    private var position = 0
    private var atStart = true
    private var finished = false

    /** Returns the next line, or null at the end of the text. */
    fun next(): Line? {
        if (finished) return null
        val line = StringBuilder()
        var truncated = false
        var sawAnything = false
        while (true) {
            val ch = read()
            if (ch < 0) {
                finished = true
                return if (sawAnything) Line(line.toString(), truncated) else null
            }
            sawAnything = true
            val c = ch.toChar()
            if (atStart) {
                atStart = false
                if (c == '\uFEFF') continue
            }
            when (c) {
                '\n' -> return Line(line.toString(), truncated)

                '\r' -> {
                    // "\r\n" is one line ending; a lone "\r" is also a line ending.
                    if (peek() == '\n'.code) read()
                    return Line(line.toString(), truncated)
                }

                else -> if (line.length < maxLineChars) line.append(c) else truncated = true
            }
        }
    }

    private fun fill(): Boolean {
        bufferLength = reader.read(buffer)
        position = 0
        return bufferLength > 0
    }

    private fun read(): Int {
        if (position >= bufferLength && !fill()) return -1
        return buffer[position++].code
    }

    private fun peek(): Int {
        if (position >= bufferLength && !fill()) return -1
        return buffer[position].code
    }
}
