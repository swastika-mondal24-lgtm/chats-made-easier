package io.github.swastikamondal24.chatsmadeeasier.core.cloud

import io.github.swastikamondal24.chatsmadeeasier.core.assist.Sampling
import java.io.IOException

/**
 * Anthropic's Messages API over plain HTTPS (ADR 0024).
 *
 * Why raw HTTP and not the official Java SDK: the SDK brings OkHttp, Jackson
 * and Kotlin reflection into an app whose rule is no new third-party
 * libraries (ADR 0007), and the app needs only one call. The request below
 * follows Anthropic's documented REST shape; the alternative is recorded in
 * the ADR in case more of the API is needed later.
 *
 * Request choices:
 * - Model `claude-opus-5-5`, Anthropic's current default model.
 * - Streaming (`"stream": true`), so the answer grows on screen and a long
 *   reply cannot hit a timeout.
 * - Adaptive thinking is always on for this model; `effort` sets how hard it
 *   thinks: "low" for drafts, "medium" for answers and lists.
 * - No temperature: this API version refuses sampling settings.
 * - `fallbacks: "default"` (beta header server-side-fallback-2026-07-01): if
 *   the model's safety classifier declines a harmless request, Anthropic runs
 *   it on its recommended fallback model on the same stream instead of
 *   returning a refusal.
 *
 * Reading the stream: each `data:` line is one JSON event. Text arrives in
 * `content_block_delta` events with a `text_delta`; thinking blocks and the
 * fallback marker are skipped. `message_delta` carries the stop reason, and a
 * final "refusal" means the whole chain declined.
 */
class ClaudeClient(private val transport: HttpTransport, private val model: String = MODEL) {
    /** The request for [prompt]. The key goes in a header, never in the body or URL. */
    fun request(key: String, prompt: String, sampling: Sampling): HttpRequest {
        val body = linkedMapOf<String, Any?>(
            "model" to model,
            "max_tokens" to MAX_TOKENS,
            "stream" to true,
            "thinking" to mapOf("type" to "adaptive"),
            "output_config" to mapOf("effort" to effortFor(sampling)),
            "fallbacks" to "default",
            "system" to SYSTEM,
            "messages" to listOf(mapOf("role" to "user", "content" to prompt))
        )
        val headers = linkedMapOf(
            "content-type" to "application/json",
            "x-api-key" to key,
            "anthropic-version" to API_VERSION,
            "anthropic-beta" to FALLBACK_BETA
        )
        return HttpRequest(URL, headers, Json.write(body))
    }

    /**
     * Sends [prompt] and returns the whole reply, passing each piece of text
     * to [onPiece] as it streams in. Blocking: call it off the main thread.
     * [stop] is asked after every line; returning true ends the read.
     */
    fun generate(
        key: String,
        prompt: String,
        sampling: Sampling,
        onPiece: (String) -> Unit,
        stop: () -> Boolean
    ): String {
        val reader = StreamReader(onPiece, stop)
        val result = try {
            transport.post(request(key, prompt, sampling), reader::line)
        } catch (_: StopReading) {
            null // the reader stopped on purpose: an error event, bad JSON, or [stop]
        } catch (e: IOException) {
            throw CloudException(CloudException.Kind.NETWORK, e)
        }
        reader.error?.let { throw CloudException(it) }
        // Stopped by the caller (cancelled): the caller discards this partial text.
        if (reader.stopped) return reader.text.toString()
        if (result == null) throw CloudException(CloudException.Kind.BAD_REPLY)
        if (result.status !in 200..299) throw CloudException(kindOf(result.status, result.errorBody))
        // A refusal can come after some text (mid-stream): the partial text is discarded.
        if (reader.stopReason == "refusal") throw CloudException(CloudException.Kind.REFUSED)
        if (reader.stopReason == null) throw CloudException(CloudException.Kind.BAD_REPLY)
        return reader.text.toString()
    }

    /** Reads server-sent events one line at a time. */
    private class StreamReader(private val onPiece: (String) -> Unit, private val stop: () -> Boolean) {
        val text = StringBuilder()
        var stopReason: String? = null
        var error: CloudException.Kind? = null
        var stopped = false

        fun line(line: String) {
            if (stop()) {
                stopped = true
                throw StopReading()
            }
            if (!line.startsWith("data:")) return // "event:" lines and blank separators
            val event = try {
                Json.parse(line.removePrefix("data:").trim())
            } catch (_: JsonException) {
                error = CloudException.Kind.BAD_REPLY
                throw StopReading()
            }
            when (event.field("type")) {
                "content_block_delta" -> if (event.field("delta", "type") == "text_delta") {
                    val piece = event.field("delta", "text") as? String ?: return
                    text.append(piece)
                    onPiece(piece)
                }

                "message_delta" -> (event.field("delta", "stop_reason") as? String)?.let { stopReason = it }

                "error" -> {
                    error = kindOfError(event.field("error", "type") as? String, 0)
                    throw StopReading()
                }
            }
        }
    }

    /** Thrown from inside the read loop to stop it; [generate] catches it before any other IOException. */
    private class StopReading : IOException("stopped")

    companion object {
        const val MODEL = "claude-opus-5-5"
        const val URL = "https://api.anthropic.com/v1/messages"
        const val API_VERSION = "2026-10-21"
        const val FALLBACK_BETA = "server-side-fallback-2026-07-01"

        /** Room for adaptive thinking plus the answer; streaming keeps a long reply safe. */
        const val MAX_TOKENS = 16_000

        /** Short, stable instructions; the feature's own prompt carries the task. */
        const val SYSTEM =
            "You help one person understand a WhatsApp group chat they exported. Follow the instructions and " +
                "the output format in their message exactly. Keep every tag such as PERSON_2, URL_3 or PHONE_1 " +
                "exactly as written and never guess who or what it hides. Plain text only, no Markdown."

        internal fun effortFor(sampling: Sampling): String = if (sampling.temperature >=
            DRAFT_TEMPERATURE
        ) {
            "low"
        } else {
            "medium"
        }

        private const val DRAFT_TEMPERATURE = 0.5

        /** Maps an error reply to a [CloudException.Kind]; the body is read for its error type only. */
        internal fun kindOf(status: Int, body: String): CloudException.Kind {
            val type = try {
                Json.parse(body).field("error", "type") as? String
            } catch (_: JsonException) {
                null
            }
            return kindOfError(type, status)
        }

        private fun kindOfError(type: String?, status: Int): CloudException.Kind = when {
            type == "authentication_error" || type == "permission_error" || status == 401 || status == 403 ->
                CloudException.Kind.BAD_KEY

            type == "rate_limit_error" || status == 429 -> CloudException.Kind.RATE_LIMITED

            type == "overloaded_error" || type == "api_error" || status >= 500 -> CloudException.Kind.BUSY

            else -> CloudException.Kind.REJECTED
        }
    }
}
