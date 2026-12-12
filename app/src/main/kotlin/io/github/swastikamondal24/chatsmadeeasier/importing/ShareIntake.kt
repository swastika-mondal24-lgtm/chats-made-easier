package io.github.swastikamondal24.chatsmadeeasier.importing

/*
 * The share sheet is an input boundary: any app can send this app an intent,
 * not only WhatsApp. Everything about an incoming share is checked here,
 * before a single byte is read:
 *
 * - action must be ACTION_SEND (ACTION_SEND_MULTIPLE is refused: one chat at a time);
 * - exactly one stream, given consistently in EXTRA_STREAM and/or ClipData;
 * - the stream must be a content:// URI (never file://, which would read paths
 *   the sender chose, and never a path we build ourselves);
 * - the declared MIME type is only a hint: the import checks the real bytes
 *   (step 7's SourceSniffer), so a ".txt" that is really a PDF is still refused.
 *
 * This file is pure Kotlin over plain values so it can be unit-tested on the
 * JVM; MainActivity extracts the values from the Intent.
 */

/** What MainActivity extracted from an incoming Intent. URIs as strings, so this stays testable. */
data class ShareRequest(
    val action: String?,
    val mimeType: String?,
    /** EXTRA_STREAM, if present. */
    val stream: String?,
    /** Every URI in the intent's ClipData, in order. */
    val clipUris: List<String>
)

sealed interface ShareCheck {
    data class Accepted(val uri: String) : ShareCheck

    data class Refused(val reason: ShareRefusal) : ShareCheck

    /** Not a share at all (for example the launcher start). Nothing to do. */
    data object NotAShare : ShareCheck
}

enum class ShareRefusal {
    /** Several files, or several different streams: share one chat at a time. */
    MULTIPLE_FILES,

    /** A share with no file attached (plain text, or a link). */
    NO_FILE,

    /** A file:// URI or another scheme: not accepted. */
    UNSUPPORTED_LOCATION
}

object ShareIntake {
    const val ACTION_SEND = "android.intent.action.SEND"
    const val ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE"

    fun check(request: ShareRequest): ShareCheck {
        if (request.action == ACTION_SEND_MULTIPLE) return ShareCheck.Refused(ShareRefusal.MULTIPLE_FILES)
        if (request.action != ACTION_SEND) return ShareCheck.NotAShare
        val all = (listOfNotNull(request.stream) + request.clipUris).distinct()
        return when {
            all.isEmpty() -> ShareCheck.Refused(ShareRefusal.NO_FILE)
            all.size > 1 -> ShareCheck.Refused(ShareRefusal.MULTIPLE_FILES)
            !all[0].startsWith("content://") -> ShareCheck.Refused(ShareRefusal.UNSUPPORTED_LOCATION)
            else -> ShareCheck.Accepted(all[0])
        }
    }
}
