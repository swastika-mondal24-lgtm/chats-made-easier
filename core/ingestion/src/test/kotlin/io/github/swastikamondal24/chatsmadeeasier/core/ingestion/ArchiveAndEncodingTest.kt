package io.github.swastikamondal24.chatsmadeeasier.core.ingestion

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ZIP handling, transcript selection, container checks and text decoding. */
class ArchiveAndEncodingTest {
    private val pipeline = ImportPipeline()
    private val chat = TestSupport.simpleChat().toByteArray()
    private val otherChat = TestSupport.simpleChat(9, a = "Kabir Shah", b = "Meera Iyer").toByteArray()

    private fun run(bytes: ByteArray, options: ImportOptions = ImportOptions(), p: ImportPipeline = pipeline) =
        p.run(TestSupport.Bytes(bytes), options)

    private fun ok(r: ImportResult) = r is ImportResult.Ready || r is ImportResult.ReviewRequired

    @Test fun `export with media imports, and skipped media bytes are counted`() {
        val media = ByteArray(3_000_000).also { Random(1).nextBytes(it) }
        for (stored in listOf(false, true)) {
            val zip = TestSupport.zip(
                "VID-0001.mp4" to media,
                "IMG-0002.jpg" to media.copyOf(1000),
                "_chat.txt" to chat,
                stored = stored
            )
            val r = run(zip)
            assertTrue("$r", r is ImportResult.Ready)
            r as ImportResult.Ready
            assertEquals(SourceKind.ZIP, r.summary.sourceKind)
            assertEquals(3, r.summary.archiveEntries)
            assertTrue(r.summary.decompressedBytes >= media.size + chat.size)
        }
    }

    @Test fun `zip bomb and entry limits stop the archive`() {
        val zeros = ByteArray(20_000_000)
        val small = ImportPipeline(ImportLimits(maxDecompressedBytes = 10_000_000))
        assertEquals(
            "Unsupported(ARCHIVE_LIMIT_EXCEEDED)",
            run(TestSupport.zip("a.bin" to zeros, "_chat.txt" to chat), p = small).toString()
        )
        val ratio = ImportPipeline(ImportLimits(ratioCheckAfterBytes = 1_000_000, maxCompressionRatio = 50))
        assertEquals(
            "Unsupported(ARCHIVE_LIMIT_EXCEEDED)",
            run(TestSupport.zip("a.bin" to zeros, "_chat.txt" to chat), p = ratio).toString()
        )
        val few = ImportPipeline(ImportLimits(maxEntries = 5))
        val many = (1..6).map { "IMG-$it.jpg" to ByteArray(10) }.toTypedArray()
        assertEquals(
            "Unsupported(ARCHIVE_LIMIT_EXCEEDED)",
            run(TestSupport.zip(*many, "_chat.txt" to chat), p = few).toString()
        )
        val tight = ImportPipeline(ImportLimits(maxTranscriptBytes = 100, maxCandidateBytes = 100))
        assertEquals("Unsupported(TOO_LARGE)", run(TestSupport.zip("_chat.txt" to chat), p = tight).toString())
    }

    @Test fun `suspicious entry names reject the archive`() {
        for (name in listOf(
            "../evil.txt",
            "/abs/chat.txt",
            "dir\\chat.txt",
            "C:/chat.txt",
            "a/../../chat.txt",
            "x".repeat(600) + ".txt"
        )) {
            assertEquals(
                name.take(20),
                "Unsupported(SUSPICIOUS_ARCHIVE)",
                run(TestSupport.zip(name to chat)).toString()
            )
        }
        assertEquals(
            "Unsupported(SUSPICIOUS_ARCHIVE)",
            run(TestSupport.zip("Chat.txt" to chat, "chat.TXT" to chat)).toString()
        )
    }

    @Test fun `archives without a chat, empty, corrupt or truncated`() {
        assertEquals(
            "Unsupported(NO_TRANSCRIPT_IN_ARCHIVE)",
            run(TestSupport.zip("IMG-1.jpg" to ByteArray(100))).toString()
        )
        assertEquals("Unsupported(NO_TRANSCRIPT_IN_ARCHIVE)", run(TestSupport.zip()).toString())
        val zip = TestSupport.zip(
            "IMG-1.jpg" to ByteArray(50_000).also {
                Random(2).nextBytes(it)
            },
            "_chat.txt" to chat
        )
        assertEquals("Unsupported(UNREADABLE_ARCHIVE)", run(zip.copyOf(zip.size / 3)).toString())
        val garbled = zip.copyOf().also { for (i in 40 until 400) it[i] = 0x55 }
        val r = run(garbled)
        assertTrue("$r", r is ImportResult.Unsupported)
    }

    @Test fun `the real chat is picked among other text files`() {
        val notes = ("shopping list\n" + "milk\n".repeat(30)).toByteArray()
        assertTrue(ok(run(TestSupport.zip("notes.txt" to notes, "WhatsApp Chat.txt" to chat))))
        // A nested archive is never opened, and a .txt that is really a ZIP is not a candidate.
        val nested = TestSupport.zip("inner.txt" to otherChat)
        assertTrue(ok(run(TestSupport.zip("shared.zip" to nested, "fake.txt" to nested, "_chat.txt" to chat))))
    }

    @Test fun `two real chats ask, and the answer selects by content`() {
        val zip = TestSupport.zip("_chat.txt" to chat, "WhatsApp Chat 2.txt" to otherChat)
        val ask = run(zip)
        assertTrue("$ask", ask is ImportResult.NeedsTranscriptSelection)
        val candidates = (ask as ImportResult.NeedsTranscriptSelection).candidates
        assertEquals(listOf(6, 9), candidates.map { it.recognisedMessages })
        val second = run(zip, ImportOptions(transcriptId = candidates[1].id)) as ImportResult.Ready
        assertEquals(9, second.conversation.messages.size)
        // Same answer works on an archive listed in the other order.
        val reordered = TestSupport.zip("WhatsApp Chat 2.txt" to otherChat, "_chat.txt" to chat)
        assertEquals(
            9,
            (
                run(
                    reordered,
                    ImportOptions(transcriptId = candidates[1].id)
                ) as ImportResult.Ready
                ).conversation.messages.size
        )
        assertEquals(
            "Unsupported(TRANSCRIPT_NOT_FOUND)",
            run(zip, ImportOptions(transcriptId = "f".repeat(16))).toString()
        )
    }

    @Test fun `binary files are refused before parsing`() {
        val pdf = "%PDF-1.7\n".toByteArray() + ByteArray(100)
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(100)
        val nul = "hello".toByteArray() + ByteArray(10) + "world".toByteArray()
        for (b in listOf(pdf, png, nul)) assertEquals("Unsupported(NOT_TEXT)", run(b).toString())
    }

    @Test fun `utf-16 with a byte-order mark imports`() {
        val text = TestSupport.simpleChat()
        val le = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + text.toByteArray(Charsets.UTF_16LE)
        val be = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + text.toByteArray(Charsets.UTF_16BE)
        assertEquals(TextEncoding.UTF_16LE, (run(le) as ImportResult.Ready).summary.encoding)
        assertEquals(TextEncoding.UTF_16BE, (run(be) as ImportResult.Ready).summary.encoding)
        val bom8 = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + text.toByteArray()
        assertTrue(run(bom8) is ImportResult.Ready)
    }

    @Test fun `utf-32 is unsupported and invalid bytes are refused`() {
        val utf32 = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0, 0) + "x".toByteArray(Charsets.UTF_32LE)
        assertEquals("Unsupported(UNSUPPORTED_ENCODING)", run(utf32).toString())
        val bytes = chat.copyOf()
        val at = String(bytes).indexOf("number")
        bytes[at] = 0xFF.toByte()
        assertEquals("Unsupported(MALFORMED_TEXT)", run(bytes).toString())
        // A replacement character that is really in the file is just text.
        val honest = TestSupport.chat(listOf("Asha Rao" to "the app showed \uFFFD here", "Ravi Kumar" to "ok"))
        assertTrue(ok(run(honest.toByteArray())))
    }

    @Test fun `multi-byte characters split across reads decode correctly`() {
        val bengali = TestSupport.chat(
            listOf(
                "Asha Rao" to "\u0986\u09AE\u09BF \u0995\u09BE\u09B2 \u09AF\u09BE\u09AC \uD83D\uDE02",
                "Ravi Kumar" to "\u09A0\u09BF\u0995 \u0986\u099B\u09C7"
            )
        )
        val whole = pipeline.run(TestSupport.Bytes(bengali.toByteArray())) as ImportResult.Ready
        for (chunk in listOf(1, 2, 3, 5)) {
            val split = pipeline.run(TestSupport.Bytes(bengali.toByteArray(), chunk = chunk)) as ImportResult.Ready
            assertEquals(
                whole.conversation.messages.map {
                    it.maskedText
                },
                split.conversation.messages.map { it.maskedText }
            )
        }
    }
}
