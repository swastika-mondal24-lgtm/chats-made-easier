package io.github.swastikamondal24.chatsmadeeasier.importing

import android.content.ContentResolver
import android.net.Uri
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportSource
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/**
 * Reads a shared or picked file through Android's ContentResolver.
 *
 * A content URI is a temporary, read-only handle the sender (or the file
 * picker) granted to this app: Python analogy, someone hands you an open-able
 * file object instead of a path. The app never turns it into a file path, never
 * asks for a lasting permission, and keeps it only while this import runs.
 *
 * Errors become IOException with no message (a provider's message could name
 * the file, which is the chat title), which the import reports as IO_ERROR.
 */
class UriImportSource(private val resolver: ContentResolver, private val uri: Uri) : ImportSource {
    /** Document URIs from WhatsApp and the picker can be opened again; the import reads the file twice. */
    override val reopenable: Boolean = true

    override fun open(): InputStream = try {
        resolver.openInputStream(uri) ?: throw IOException()
    } catch (_: FileNotFoundException) {
        throw IOException()
    } catch (_: SecurityException) {
        // The grant expired or was revoked (for example after the sending app closed).
        throw IOException()
    } catch (_: IllegalArgumentException) {
        throw IOException()
    }

    override fun toString(): String = "UriImportSource(<uri>)"
}
