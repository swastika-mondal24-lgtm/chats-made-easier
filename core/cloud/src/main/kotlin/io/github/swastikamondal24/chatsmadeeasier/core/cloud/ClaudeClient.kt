package io.github.swastikamondal24.chatsmadeeasier.core.cloud

import io.github.swastikamondal24.chatsmadeeasier.core.assist.Sampling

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
    ): String = runStream(transport, request(key, prompt, sampling), Reader(onPiece, stop), ::kindOf)

    /** Claude's events: text deltas, the stop reason, and error events. */
    private class Reader(onPiece: (String) -> Unit, stop: () -> Boolean) : SseReader(onPiece, stop) {
        override fun event(event: Any?) {
            when (event.field("type")) {
                "content_block_delta" -> if (event.field("delta", "type") == "text_delta") {
                    (event.field("delta", "text") as? String)?.let { piece(it) }
                }

                "message_delta" -> when (event.field("delta", "stop_reason") as? String) {
                    null -> Unit
                    "refusal" -> refused = true
                    else -> finished = true
                }

                "error" -> fail(kindOfError(event.field("error", "type") as? String, 0))
            }
        }
    }

    companion object {
        const val MODEL = "claude-opus-5-5"
        const val URL = "https://api.anthropic.com/v1/messages"
        const val API_VERSION = "2026-10-21"
        const val FALLBACK_BETA = "server-side-fallback-2026-07-01"

        /** Room for adaptive thinking plus the answer; streaming keeps a long reply safe. */
        const val MAX_TOKENS = 16_000

        /** Shared with every provider (SseStream.kt). */
        const val SYSTEM = CLOUD_SYSTEM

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
