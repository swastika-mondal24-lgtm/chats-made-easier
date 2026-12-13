package io.github.swastikamondal24.chatsmadeeasier.core.cloud

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.assist.ChatContext
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Language
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Prompts
import io.github.swastikamondal24.chatsmadeeasier.core.assist.Sampling
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.MessageKind
import java.io.IOException
import java.time.LocalDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Synthetic chats and recorded-shape replies only: no network, no real key, no real person. */
class CloudTest {
    private val p1 = Alias("PERSON_1")
    private val p2 = Alias("PERSON_2")
    private val url1 = Alias("URL_1")
    private val values = mapOf(p1 to "Asha Verma", p2 to "Ravi", url1 to "https://example.org/plan")
    private val fakeKey = "sk-ant-test-" + "0".repeat(8)

    private fun msg(seq: Long, who: Alias, text: String) =
        AnalysisMessage(seq, LocalDateTime.of(2026, 3, 14, 9, 0).plusMinutes(seq), who, MessageKind.TEXT, text)

    private val chat = listOf(
        msg(1, p1, "PERSON_2 can you book the hall for friday?"),
        msg(2, p2, "yes, booked. details at URL_1"),
        msg(3, p1, "thanks, posters by thursday then")
    )

    private fun prompt(question: String) = Prompts.ask(ChatContext(chat), question, Language.ENGLISH)

    /** Server-sent events in the documented shape, as the API streams them. */
    private fun stream(vararg pieces: String, stop: String = "end_turn"): List<String> = buildList {
        add("event: message_start")
        add("data: {\"type\":\"message_start\",\"message\":{\"id\":\"msg_1\",\"type\":\"message\"}}")
        add("")
        add(
            "data: {\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"thinking\",\"thinking\":\"\"}}"
        )
        add(
            "data: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"thinking_delta\",\"thinking\":\"\"}}"
        )
        for (p in pieces) {
            add("event: content_block_delta")
            add(
                "data: {\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"text_delta\",\"text\":" +
                    Json.quote(p) +
                    "}}"
            )
            add("")
        }
        add("data: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"$stop\"},\"usage\":{\"output_tokens\":12}}")
        add("data: {\"type\":\"message_stop\"}")
    }

    private class Fake(val lines: List<String>, val status: Int = 200, val error: String = "") : HttpTransport {
        var sent: HttpRequest? = null
        override fun post(request: HttpRequest, onLine: (String) -> Unit): HttpResult {
            sent = request
            if (status in 200..299) lines.forEach(onLine)
            return HttpResult(status, error)
        }
    }

    @Test fun theRequestFollowsTheDocumentedShapeAndKeepsTheKeyInAHeader() {
        val req = ClaudeClient(Fake(emptyList())).request(fakeKey, "hello", Sampling.EXACT)
        assertEquals("https://api.anthropic.com/v1/messages", req.url)
        assertEquals(fakeKey, req.headers["x-api-key"])
        assertEquals("2026-10-21", req.headers["anthropic-version"])
        assertEquals("server-side-fallback-2026-07-01", req.headers["anthropic-beta"])
        val body = Json.parse(req.body)
        assertEquals("claude-opus-5-5", body.field("model"))
        assertEquals(true, body.field("stream"))
        assertEquals("adaptive", body.field("thinking", "type"))
        assertEquals("medium", body.field("output_config", "effort"))
        assertEquals("default", body.field("fallbacks"))
        assertEquals(null, body.field("temperature"))
        assertFalse(req.body.contains(fakeKey))
        assertFalse(req.toString().contains(fakeKey))
        assertEquals("low", ClaudeClient.effortFor(Sampling.DRAFT))
    }

    @Test fun aStreamedReplyIsJoinedAndShownPieceByPiece() = runBlocking {
        val fake = Fake(stream("PERSON_2 booked ", "the hall [2]."))
        val pieces = mutableListOf<String>()
        val gen = CloudGenerator(CloudProvider.CLAUDE, fakeKey, SendMode.MASKED, values, fake)
        val reply = gen.generate(prompt("who booked the hall?"), Sampling.EXACT) { pieces += it }
        assertEquals("PERSON_2 booked the hall [2].", reply)
        assertEquals(listOf("PERSON_2 booked ", "the hall [2]."), pieces)
        // Masked: no name or link leaves the phone.
        val sent = Json.parse(fake.sent!!.body).field("messages") as List<*>
        val content = sent.single().field("content") as String
        assertTrue(content.contains("PERSON_2") && content.contains("URL_1"))
        assertFalse(content.contains("Ravi") || content.contains("example.org"))
    }

    @Test fun unmaskedSendsNamesAndLinksAndTagsThemAgainInTheReply() = runBlocking {
        val fake = Fake(stream("Ravi booked it; asha verma asked. See https://example.org/plan [2]"))
        val gen = CloudGenerator(CloudProvider.CLAUDE, fakeKey, SendMode.UNMASKED, values, fake)
        val reply = gen.generate(prompt("who booked the hall?"), Sampling.EXACT) {}
        val content = (Json.parse(fake.sent!!.body).field("messages") as List<*>).single().field("content") as String
        assertTrue(content.contains("Ravi can you book") && content.contains("https://example.org/plan"))
        assertEquals("PERSON_2 booked it; PERSON_1 asked. See URL_1 [2]", reply)
        // A name inside another word is left alone.
        assertEquals("Ravindra", Unmasker(values).hide("Ravindra"))
    }

    @Test fun aPhoneNumberTypedIntoTheQuestionStopsTheSendInBothModes() = runBlocking {
        val number = listOf("98", "765", "432", "10").joinToString("") // built at runtime (privacy guard)
        for (mode in SendMode.entries) {
            val fake = Fake(stream("x"))
            try {
                CloudGenerator(CloudProvider.CLAUDE, fakeKey, mode, values, fake)
                    .generate(prompt("call +91 $number and ask PERSON_2"), Sampling.EXACT) {}
                fail("a phone number must not be sent ($mode)")
            } catch (e: CloudException) {
                assertEquals(CloudException.Kind.LOOKS_PRIVATE, e.kind)
            }
            assertEquals(null, fake.sent)
        }
    }

    @Test fun aNormalMaskedPromptPassesTheOutgoingCheck() {
        assertEquals(0, OutgoingCheck().blockingFindings(prompt("when are the posters due?")))
    }

    @Test fun errorsBecomeKindsWithoutTheProvidersText() = runBlocking {
        val cases = listOf(
            401 to
                "{\"type\":\"error\",\"error\":{\"type\":\"authentication_error\",\"message\":\"invalid x-api-key\"}}",
            429 to "{\"type\":\"error\",\"error\":{\"type\":\"rate_limit_error\",\"message\":\"slow down\"}}",
            529 to "{\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"Overloaded\"}}",
            400 to "{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\",\"message\":\"too long\"}}",
            502 to "<html>bad gateway</html>"
        )
        val expected = listOf(
            CloudException.Kind.BAD_KEY,
            CloudException.Kind.RATE_LIMITED,
            CloudException.Kind.BUSY,
            CloudException.Kind.REJECTED,
            CloudException.Kind.BUSY
        )
        for ((i, case) in cases.withIndex()) {
            try {
                CloudGenerator(
                    CloudProvider.CLAUDE,
                    fakeKey,
                    SendMode.MASKED,
                    values,
                    Fake(emptyList(), case.first, case.second)
                )
                    .generate(prompt("hi"), Sampling.EXACT) {}
                fail("status ${case.first} must fail")
            } catch (e: CloudException) {
                assertEquals(expected[i], e.kind)
                assertFalse(e.message.orEmpty().contains("x-api-key"))
            }
        }
    }

    @Test fun aRefusalAnErrorEventOrALostConnectionFails() = runBlocking {
        val refused = Fake(stream("partial", stop = "refusal"))
        val midStreamError = Fake(
            listOf("data: {\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\",\"message\":\"Overloaded\"}}")
        )
        val cut = Fake(stream("half").dropLast(2)) // no stop reason: the stream ended early
        val broken = HttpTransport { _, _ -> throw IOException("reset") }
        val kinds = listOf(refused, midStreamError, cut, broken).map { t ->
            try {
                CloudGenerator(
                    CloudProvider.CLAUDE,
                    fakeKey,
                    SendMode.MASKED,
                    values,
                    t
                ).generate(prompt("hi"), Sampling.EXACT) {
                }
                null
            } catch (e: CloudException) {
                e.kind
            }
        }
        assertEquals(
            listOf(
                CloudException.Kind.REFUSED,
                CloudException.Kind.BUSY,
                CloudException.Kind.BAD_REPLY,
                CloudException.Kind.NETWORK
            ),
            kinds
        )
    }

    @Test fun noKeyMeansNoRequest() = runBlocking {
        val fake = Fake(stream("x"))
        try {
            CloudGenerator(CloudProvider.CLAUDE, " ", SendMode.MASKED, values, fake).generate("hi", Sampling.EXACT) {}
            fail("no key")
        } catch (e: CloudException) {
            assertEquals(CloudException.Kind.NO_KEY, e.kind)
        }
        assertEquals(null, fake.sent)
    }

    @Test fun theRealTransportRefusesOtherHostsAndPlainHttp() {
        val t = UrlConnectionTransport()
        for (url in listOf(
            "http://api.anthropic.com/v1/messages",
            "https://example.org/v1/messages",
            "https://api.anthropic.com:8443/v1/messages",
            "https://user" + "@" + "api.anthropic.com/v1/messages" // a user part; built so it is not read as an email
        )) {
            try {
                t.post(HttpRequest(url, emptyMap(), "{}")) {}
                fail("must refuse $url")
            } catch (e: IOException) {
                assertEquals("host not allowed", e.message)
            }
        }
    }

    @Test fun jsonReadsAndWritesWhatTheStreamNeedsAndRefusesJunk() {
        val v = Json.parse("{\"a\":[1,2.5,true,null,\"x\\n\\u00e9\"],\"b\":{\"c\":\"d\"}}")
        assertEquals("d", v.field("b", "c"))
        assertEquals(listOf(1.0, 2.5, true, null, "x\n\u00e9"), v.field("a"))
        assertEquals("\"a\\\"b\\u00e9\\n\"", Json.quote("a\"b\u00e9\n"))
        assertEquals("{\"k\":[1,\"v\",false]}", Json.write(mapOf("k" to listOf(1, "v", false))))
        for (bad in listOf("{", "[1,]", "{\"a\" 1}", "\"\\x\"", "tru", "[1] 2", "[".repeat(100) + "]".repeat(100))) {
            try {
                Json.parse(bad)
                fail("must refuse $bad")
            } catch (_: JsonException) {
            }
        }
    }

    // ---- Gemini ----

    private val geminiKey = "AIza" + "x".repeat(30)

    private fun geminiChunk(text: String, finish: String? = null, thought: Boolean = false): String {
        val part = "{\"text\":" + Json.quote(text) + (if (thought) ",\"thought\":true" else "") + "}"
        val end = finish?.let { ",\"finishReason\":\"$it\"" } ?: ""
        return "data: {\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[$part]}$end}]}"
    }

    @Test fun geminiStreamsTextSkipsThoughtsAndKeepsTheKeyOutOfTheUrl() = runBlocking {
        val fake = Fake(
            listOf(
                geminiChunk("planning", thought = true),
                "",
                geminiChunk("PERSON_2 booked "),
                "",
                geminiChunk("the hall [2].", finish = "STOP")
            )
        )
        val pieces = mutableListOf<String>()
        val reply = CloudGenerator(CloudProvider.GEMINI, geminiKey, SendMode.MASKED, values, fake)
            .generate(prompt("who booked the hall?"), Sampling.EXACT) { pieces += it }
        assertEquals("PERSON_2 booked the hall [2].", reply)
        assertEquals(2, pieces.size)
        val sent = fake.sent!!
        assertEquals(
            "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:streamGenerateContent?alt=sse",
            sent.url
        )
        assertEquals(geminiKey, sent.headers["x-goog-api-key"])
        assertFalse(sent.url.contains(geminiKey) || sent.body.contains(geminiKey))
        val body = Json.parse(sent.body)
        val text = (
            (
                body.field(
                    "contents"
                ) as List<*>
                ).single().field("parts") as List<*>
            ).single().field("text") as String
        assertTrue(text.contains("PERSON_2") && !text.contains("Ravi"))
        assertTrue(CloudProvider.GEMINI.host in CloudProvider.HOSTS)
    }

    @Test fun geminiSafetyStopsBlocksAndErrorsBecomeKinds() = runBlocking {
        suspend fun run(t: HttpTransport) = try {
            CloudGenerator(
                CloudProvider.GEMINI,
                geminiKey,
                SendMode.MASKED,
                values,
                t
            ).generate(prompt("hi"), Sampling.EXACT) {
            }
            null
        } catch (e: CloudException) {
            e.kind
        }
        val badKey = "{\"error\":{\"code\":400,\"message\":\"API key not valid.\",\"status\":\"INVALID_ARGUMENT\"," +
            "\"details\":[{\"@type\":\"type.googleapis.com/google.rpc.ErrorInfo\",\"reason\":\"API_KEY_INVALID\"}]}}"
        val kinds = listOf(
            Fake(listOf(geminiChunk("partial"), geminiChunk("", finish = "SAFETY"))),
            Fake(listOf("data: {\"promptFeedback\":{\"blockReason\":\"PROHIBITED_CONTENT\"}}")),
            Fake(emptyList(), 400, badKey),
            Fake(emptyList(), 429, "{\"error\":{\"code\":429,\"status\":\"RESOURCE_EXHAUSTED\"}}"),
            Fake(emptyList(), 503, "{\"error\":{\"code\":503,\"status\":\"UNAVAILABLE\"}}"),
            Fake(listOf(geminiChunk("cut off")))
        ).map { run(it) }
        assertEquals(
            listOf(
                CloudException.Kind.REFUSED,
                CloudException.Kind.REFUSED,
                CloudException.Kind.BAD_KEY,
                CloudException.Kind.RATE_LIMITED,
                CloudException.Kind.BUSY,
                CloudException.Kind.BAD_REPLY
            ),
            kinds
        )
        val capped = CloudGenerator(
            CloudProvider.GEMINI,
            geminiKey,
            SendMode.MASKED,
            values,
            Fake(listOf(geminiChunk("long", finish = "MAX_TOKENS")))
        )
            .generate(prompt("hi"), Sampling.EXACT) {}
        assertEquals("MAX_TOKENS keeps the text", "long", capped)
    }

    @Test fun bothGoogleKeyFormatsAreAcceptedAndNeitherCanBeSentInAPrompt() {
        val auth = "AQ." + "Ab" + "x".repeat(45)
        val standard = "AIza" + "y".repeat(35)
        assertTrue(CloudProvider.GEMINI.looksLikeKey(auth) && CloudProvider.GEMINI.looksLikeKey(standard))
        assertFalse(CloudProvider.GEMINI.looksLikeKey("sk-ant-" + "z".repeat(30)))
        assertFalse(CloudProvider.CLAUDE.looksLikeKey(auth))
        assertTrue(OutgoingCheck().blockingFindings(prompt("my key is $auth")) > 0)
    }
}
