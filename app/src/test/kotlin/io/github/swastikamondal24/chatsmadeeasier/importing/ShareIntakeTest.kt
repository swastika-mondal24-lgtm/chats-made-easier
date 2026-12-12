package io.github.swastikamondal24.chatsmadeeasier.importing

import org.junit.Assert.assertEquals
import org.junit.Test

/** The share sheet is an input boundary: every malformed share is refused before any byte is read. */
class ShareIntakeTest {
    private val doc = "content://com.example.provider/doc/1"

    private fun send(stream: String?, clip: List<String> = emptyList(), action: String = ShareIntake.ACTION_SEND) =
        ShareIntake.check(ShareRequest(action, "text/plain", stream, clip))

    @Test fun `one content stream is accepted`() {
        assertEquals(ShareCheck.Accepted(doc), send(doc))
    }

    @Test fun `the same uri in the stream and the clip counts once`() {
        assertEquals(ShareCheck.Accepted(doc), send(doc, listOf(doc)))
    }

    @Test fun `a uri only in the clip is accepted`() {
        assertEquals(ShareCheck.Accepted(doc), send(null, listOf(doc)))
    }

    @Test fun `two different files are refused`() {
        assertEquals(ShareCheck.Refused(ShareRefusal.MULTIPLE_FILES), send(doc, listOf("content://x/2")))
    }

    @Test fun `send multiple is refused even with one file`() {
        assertEquals(
            ShareCheck.Refused(ShareRefusal.MULTIPLE_FILES),
            send(doc, action = ShareIntake.ACTION_SEND_MULTIPLE)
        )
    }

    @Test fun `a share without a file is refused`() {
        assertEquals(ShareCheck.Refused(ShareRefusal.NO_FILE), send(null))
    }

    @Test fun `file and other schemes are refused`() {
        assertEquals(ShareCheck.Refused(ShareRefusal.UNSUPPORTED_LOCATION), send("file:///sdcard/chat.txt"))
        assertEquals(ShareCheck.Refused(ShareRefusal.UNSUPPORTED_LOCATION), send("https://example.com/chat.txt"))
        // Case matters: Android content URIs are lower-case "content".
        assertEquals(ShareCheck.Refused(ShareRefusal.UNSUPPORTED_LOCATION), send("CONTENT://x/1"))
    }

    @Test fun `a launcher start is not a share`() {
        assertEquals(ShareCheck.NotAShare, send(null, action = "android.intent.action.MAIN"))
        assertEquals(ShareCheck.NotAShare, ShareIntake.check(ShareRequest(null, null, null, emptyList())))
    }
}
