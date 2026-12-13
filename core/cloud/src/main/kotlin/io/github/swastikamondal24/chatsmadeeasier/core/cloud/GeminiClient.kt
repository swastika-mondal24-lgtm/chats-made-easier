package io.github.swastikamondal24.chatsmadeeasier.core.cloud

/**
 * Google's Gemini API over plain HTTPS (ADR 0024), the same way as
 * [ClaudeClient]: no SDK, the key in a header, the reply streamed.
 *
 * Request choices:
 * - `models/gemini-3.8-flash:streamGenerateContent?alt=sse`: the Flash model
 *   Google's quickstart uses, which has a free tier. `alt=sse` makes the
 *   reply server-sent events, one GenerateContentResponse per `data:` line.
 * - The key goes in the `x-goog-api-key` header, never in the URL, so it
 *   cannot end up in a log of URLs.
 * - `systemInstruction` carries the shared rules; no temperature or length
 *   settings, so the model's own defaults apply (Google recommends its
 *   defaults for its newest models).
 *
 * Free tier: Google's pricing page says free-tier prompts and replies are
 * used to improve Google's products (paid tier: not used). The app cannot
 * tell which tier a key is on, so the consent dialog says this whenever
 * Gemini is chosen (THREAT_MODEL T40).
 *
 * Reading the stream: text is in `candidates[0].content.parts[].text`; parts
 * marked `thought: true` are the model's thinking and are skipped. A
 * `finishReason` of STOP or MAX_TOKENS ends normally; any other reason
 * (SAFETY, RECITATION, PROHIBITED_CONTENT and so on), or a
 * `promptFeedback.blockReason`, means the model declined.
 */
class GeminiClient(private val transport: HttpTransport, private val model: String = MODEL) {
    fun request(key: String, prompt: String): HttpRequest {
        val body = linkedMapOf<String, Any?>(
            "systemInstruction" to mapOf("parts" to listOf(mapOf("text" to CLOUD_SYSTEM))),
            "contents" to listOf(mapOf("role" to "user", "parts" to listOf(mapOf("text" to prompt))))
        )
        val headers = linkedMapOf(
            "content-type" to "application/json",
            "x-goog-api-key" to key
        )
        return HttpRequest("$BASE$model:streamGenerateContent?alt=sse", headers, Json.write(body))
    }

    /** Like [ClaudeClient.generate]: blocking, streamed to [onPiece], stopped when [stop] returns true. */
    fun generate(key: String, prompt: String, onPiece: (String) -> Unit, stop: () -> Boolean): String =
        runStream(transport, request(key, prompt), Reader(onPiece, stop), ::kindOf)

    private class Reader(onPiece: (String) -> Unit, stop: () -> Boolean) : SseReader(onPiece, stop) {
        override fun event(event: Any?) {
            (event.field("error", "status") as? String)?.let { fail(kindOfStatus(it, 0, event)) }
            if (event.field("promptFeedback", "blockReason") != null) {
                refused = true
                return
            }
            val candidate = (event.field("candidates") as? List<*>)?.firstOrNull() ?: return
            (candidate.field("content", "parts") as? List<*>)?.forEach { part ->
                if (part.field("thought") != true) (part.field("text") as? String)?.let { piece(it) }
            }
            when (candidate.field("finishReason") as? String) {
                null, "FINISH_REASON_UNSPECIFIED" -> Unit
                "STOP", "MAX_TOKENS" -> finished = true
                else -> refused = true
            }
        }
    }

    companion object {
        const val MODEL = "gemini-3.8-flash"
        const val BASE = "https://generativelanguage.googleapis.com/v1beta/models/"

        /** Maps an error reply (`{"error": {"code", "status", "details"}}`) to a [CloudException.Kind]. */
        internal fun kindOf(status: Int, body: String): CloudException.Kind {
            val parsed = try {
                Json.parse(body)
            } catch (_: JsonException) {
                null
            }
            return kindOfStatus(parsed.field("error", "status") as? String, status, parsed)
        }

        private fun kindOfStatus(code: String?, status: Int, parsed: Any?): CloudException.Kind {
            // A wrong key comes back as 400 INVALID_ARGUMENT with the reason API_KEY_INVALID.
            val reasons = (parsed.field("error", "details") as? List<*>).orEmpty().mapNotNull { it.field("reason") }
            return when {
                "API_KEY_INVALID" in reasons || code == "UNAUTHENTICATED" || code == "PERMISSION_DENIED" ||
                    status == 401 || status == 403 -> CloudException.Kind.BAD_KEY

                code == "RESOURCE_EXHAUSTED" || status == 429 -> CloudException.Kind.RATE_LIMITED

                code == "UNAVAILABLE" || code == "INTERNAL" || code == "DEADLINE_EXCEEDED" || status >= 500 ->
                    CloudException.Kind.BUSY

                else -> CloudException.Kind.REJECTED
            }
        }
    }
}
