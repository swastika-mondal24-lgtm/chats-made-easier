package io.github.swastikamondal24.chatsmadeeasier.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PersistableBundle
import android.provider.CalendarContract
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.net.toUri
import io.github.swastikamondal24.chatsmadeeasier.R
import io.github.swastikamondal24.chatsmadeeasier.ui.components.QuietButton
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.Spacing
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Step 13c (ADR 0021): links put back over URL tags, with Copy and Open.
 *
 * Opening hands the link to the phone's browser: this app has no internet
 * permission and fetches nothing itself. Only http and https links open;
 * anything else ("javascript:", "intent:", "file:") can only be copied, so a
 * link someone pasted into a chat cannot start another app or read a file.
 * The person taps Open on purpose, after seeing the whole link.
 */
object Links {
    /** The link as a web address a browser can open, or null when it is not an http(s) link with a host. */
    fun webUri(link: String): Uri? {
        val text = link.trim()
        val web = when {
            text.startsWith("https://", ignoreCase = true) || text.startsWith("http://", ignoreCase = true) -> text
            text.startsWith("www.", ignoreCase = true) -> "https://$text"
            else -> return null
        }
        val uri = web.toUri()
        val scheme = uri.scheme?.lowercase()
        return uri.takeIf { (scheme == "https" || scheme == "http") && !it.host.isNullOrBlank() }
    }

    /** Opens [link] in the browser. False when it is not a web link or no app can open it. */
    fun open(context: Context, link: String): Boolean {
        val uri = webUri(link) ?: return false
        return try {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}

/**
 * Step 13d: "Add to calendar" for a timetable row. Opens the phone's calendar
 * app with the event filled in; the person checks it and saves it there. No
 * calendar permission: this app never reads or writes the calendar itself,
 * and nothing is added until the person taps Save in their calendar app.
 */
object CalendarLink {
    private val LENGTH: Duration = Duration.ofHours(1)

    /** False when no calendar app can take the event. */
    fun add(context: Context, title: String, start: LocalDateTime, allDay: Boolean): Boolean {
        val begin = start.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val intent = Intent(Intent.ACTION_INSERT)
            .setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, begin + LENGTH.toMillis())
            .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay)
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }
}

/**
 * Copies [text] (names and links put back) marked sensitive, so Android 13+
 * hides it from the clipboard preview and keyboards' clipboard suggestions.
 * The string key is ClipDescription.EXTRA_IS_SENSITIVE, written out so it
 * compiles for API 29.
 */
fun copySensitive(context: Context, text: String) {
    val clip = ClipData.newPlainText("Chats Made Easier", text)
    clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
}

/** One link, shown whole, with Copy and (for web links) Open. */
@Composable
fun LinkRow(link: String, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Column(modifier.fillMaxWidth()) {
        Text(
            link,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis
        )
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            QuietButton(stringResource(R.string.link_copy), { copySensitive(context, link) })
            if (Links.webUri(link) != null) {
                QuietButton(
                    stringResource(R.string.link_open),
                    { Links.open(context, link) },
                    Modifier.testTag("open_link")
                )
            }
        }
    }
}
