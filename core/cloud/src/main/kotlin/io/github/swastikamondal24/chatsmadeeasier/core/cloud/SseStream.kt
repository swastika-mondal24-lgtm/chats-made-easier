package io.github.swastikamondal24.chatsmadeeasier.core.cloud

import java.io.IOException

/**
 * What every provider client shares: send one request, read the reply as
 * server-sent events (one `data: {json}` line per event), and turn failures
 * into [CloudException] kinds. Each provider says only how to read its own
 * events ([SseReader.event]) and its own error bodies.
 *
 * (Python analogy: a base class with a template method; subclasses fill in
 * `on_event`.)
 */
internal abstract class SseReader(private val onPiece: (String) -> Unit, private val stop: () -> Boolean) {
    val text = StringBuilder()
    var error: CloudException.Kind? = null
        private set
    var stopped = false
        private set

    /** True once the provider said the reply ended normally. */
    var finished = false
        protected set

    /** True once the provider said the model declined. */
    var refused = false
        protected set

    fun line(line: String) {
        if (stop()) {
            stopped = true
            throw StopReading()
        }
        if (!line.startsWith("data:")) return // "event:" lines and blank separators
        val event = try {
            Json.parse(line.removePrefix("data:").trim())
        } catch (_: JsonException) {
            fail(CloudException.Kind.BAD_REPLY)
        }
        event(event)
    }

    /** One parsed event. Call [piece] for answer text and [fail] to stop with an error. */
    protected abstract fun event(event: Any?)

    protected fun piece(p: String) {
        if (p.isEmpty()) return
        text.append(p)
        onPiece(p)
    }

    protected fun fail(kind: CloudException.Kind): Nothing {
        error = kind
        throw StopReading()
    }
}

/** Thrown from inside the read loop to stop it; [runStream] catches it before any other IOException. */
internal class StopReading : IOException("stopped")

/**
 * Sends [request] through [transport] and returns the reply's text.
 * [kindOf] maps an HTTP error (status and body) to a failure kind.
 */
internal fun runStream(
    transport: HttpTransport,
    request: HttpRequest,
    reader: SseReader,
    kindOf: (Int, String) -> CloudException.Kind
): String {
    val result = try {
        transport.post(request, reader::line)
    } catch (_: StopReading) {
        null // the reader stopped on purpose: an error event, bad JSON, or a stop request
    } catch (e: IOException) {
        throw CloudException(CloudException.Kind.NETWORK, e)
    }
    reader.error?.let { throw CloudException(it) }
    // Stopped by the caller (cancelled): the caller discards this partial text.
    if (reader.stopped) return reader.text.toString()
    if (result == null) throw CloudException(CloudException.Kind.BAD_REPLY)
    if (result.status !in 200..299) throw CloudException(kindOf(result.status, result.errorBody))
    // A refusal can come after some text (mid-stream): the partial text is discarded.
    if (reader.refused) throw CloudException(CloudException.Kind.REFUSED)
    if (!reader.finished) throw CloudException(CloudException.Kind.BAD_REPLY)
    return reader.text.toString()
}

/** The short, stable instructions every provider gets; the feature's own prompt carries the task. */
internal const val CLOUD_SYSTEM =
    "You help one person understand a WhatsApp group chat they exported. Follow the instructions and " +
        "the output format in their message exactly. Keep every tag such as PERSON_2, URL_3 or PHONE_1 " +
        "exactly as written and never guess who or what it hides. Plain text only, no Markdown."
