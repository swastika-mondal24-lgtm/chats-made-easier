package io.github.swastikamondal24.chatsmadeeasier.core.cloud

/**
 * The little JSON this module needs: writing a request body, and reading the
 * small event objects a provider streams back. A whole JSON library would be
 * a new third-party dependency (ADR 0007) for about 150 lines of work.
 *
 * Reading returns plain Kotlin values, as Python's `json.loads` does:
 * objects become Map<String, Any?>, arrays List<Any?>, numbers Double,
 * and true/false/null become Boolean/null.
 *
 * Limits keep hostile input cheap: nesting deeper than [MAX_DEPTH] and text
 * longer than [MAX_CHARS] are refused, and the reader never recurses more
 * than [MAX_DEPTH] times, so it cannot overflow the stack.
 */
internal object Json {
    const val MAX_DEPTH = 64
    const val MAX_CHARS = 1_000_000

    /** [text] as a JSON string literal. Everything outside printable ASCII is escaped as \\uXXXX. */
    fun quote(text: String): String {
        val out = StringBuilder(text.length + 16).append('"')
        for (c in text) {
            when {
                c == '"' -> out.append("\\\"")
                c == '\\' -> out.append("\\\\")
                c == '\n' -> out.append("\\n")
                c == '\r' -> out.append("\\r")
                c == '\t' -> out.append("\\t")
                c < ' ' || c > '~' -> out.append("\\u").append(String.format(java.util.Locale.ROOT, "%04x", c.code))
                else -> out.append(c)
            }
        }
        return out.append('"').toString()
    }

    /** Writes a request body from maps, lists, strings, numbers, booleans and nulls. */
    fun write(value: Any?): String = StringBuilder().also { write(value, it, 0) }.toString()

    private fun write(value: Any?, out: StringBuilder, depth: Int) {
        require(depth < MAX_DEPTH) { "too deep" }
        when (value) {
            null -> out.append("null")

            is String -> out.append(quote(value))

            is Boolean -> out.append(value)

            is Int, is Long -> out.append(value)

            is Double -> {
                require(value.isFinite()) { "not a JSON number" }
                out.append(value)
            }

            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) out.append(',')
                    first = false
                    out.append(quote(k as String)).append(':')
                    write(v, out, depth + 1)
                }
                out.append('}')
            }

            is List<*> -> {
                out.append('[')
                value.forEachIndexed { i, v ->
                    if (i > 0) out.append(',')
                    write(v, out, depth + 1)
                }
                out.append(']')
            }

            else -> throw IllegalArgumentException("cannot write ${value::class.simpleName}")
        }
    }

    /** Reads one JSON value; throws [JsonException] on anything malformed. */
    fun parse(text: String): Any? {
        if (text.length > MAX_CHARS) throw JsonException("too long")
        val reader = Reader(text)
        val value = reader.value(0)
        reader.skipSpace()
        if (!reader.atEnd()) throw JsonException("trailing text")
        return value
    }

    private class Reader(private val s: String) {
        private var i = 0

        fun atEnd() = i >= s.length

        fun skipSpace() {
            while (i < s.length && s[i] in " \t\r\n") i++
        }

        fun value(depth: Int): Any? {
            if (depth >= MAX_DEPTH) throw JsonException("too deep")
            skipSpace()
            if (atEnd()) throw JsonException("unexpected end")
            return when (val c = s[i]) {
                '{' -> obj(depth)
                '[' -> array(depth)
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (c == '-' || c in '0'..'9') number() else throw JsonException("unexpected character")
            }
        }

        private fun obj(depth: Int): Map<String, Any?> {
            i++ // {
            val out = LinkedHashMap<String, Any?>()
            skipSpace()
            if (peek() == '}') {
                i++
                return out
            }
            while (true) {
                skipSpace()
                if (peek() != '"') throw JsonException("expected a key")
                val key = string()
                skipSpace()
                expect(':')
                out[key] = value(depth + 1)
                skipSpace()
                when (next()) {
                    ',' -> continue
                    '}' -> return out
                    else -> throw JsonException("expected , or }")
                }
            }
        }

        private fun array(depth: Int): List<Any?> {
            i++ // [
            val out = ArrayList<Any?>()
            skipSpace()
            if (peek() == ']') {
                i++
                return out
            }
            while (true) {
                out.add(value(depth + 1))
                skipSpace()
                when (next()) {
                    ',' -> continue
                    ']' -> return out
                    else -> throw JsonException("expected , or ]")
                }
            }
        }

        private fun string(): String {
            i++ // opening quote
            val out = StringBuilder()
            while (true) {
                val c = next()
                when {
                    c == '"' -> return out.toString()

                    c == '\\' -> when (next()) {
                        '"' -> out.append('"')

                        '\\' -> out.append('\\')

                        '/' -> out.append('/')

                        'b' -> out.append('\b')

                        'f' -> out.append('\u000C')

                        'n' -> out.append('\n')

                        'r' -> out.append('\r')

                        't' -> out.append('\t')

                        'u' -> {
                            if (i + 4 > s.length) throw JsonException("bad escape")
                            val code = s.substring(i, i + 4).toIntOrNull(16) ?: throw JsonException("bad escape")
                            out.append(code.toChar())
                            i += 4
                        }

                        else -> throw JsonException("bad escape")
                    }

                    c < ' ' -> throw JsonException("control character in string")

                    else -> out.append(c)
                }
            }
        }

        private fun number(): Double {
            val start = i
            while (i < s.length && (s[i] in "+-.eE" || s[i] in '0'..'9')) i++
            return s.substring(start, i).toDoubleOrNull() ?: throw JsonException("bad number")
        }

        private fun literal(word: String, value: Any?): Any? {
            if (!s.startsWith(word, i)) throw JsonException("bad literal")
            i += word.length
            return value
        }

        private fun peek(): Char = if (atEnd()) throw JsonException("unexpected end") else s[i]

        private fun next(): Char = peek().also { i++ }

        private fun expect(c: Char) {
            if (next() != c) throw JsonException("expected $c")
        }
    }
}

/** Malformed JSON. The message names the problem only, never the text. */
internal class JsonException(message: String) : Exception(message)

/** `obj["a"]["b"]` for parsed JSON, or null when any step is missing or of another type. */
internal fun Any?.field(vararg path: String): Any? {
    var at: Any? = this
    for (key in path) at = (at as? Map<*, *>)?.get(key) ?: return null
    return at
}
