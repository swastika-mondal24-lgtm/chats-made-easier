package io.github.swastikamondal24.chatsmadeeasier.model

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.IOException

/**
 * A model file chosen in the system file picker. Reads the size the provider
 * reports (so an unknown file is refused before a multi-GB copy), and opens
 * the content through the one-time grant the picker gave. No storage
 * permission, no file path (see UriImportSource).
 */
fun modelFileOf(resolver: ContentResolver, uri: Uri): ModelFile {
    val size = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.SIZE)
            if (c.moveToFirst() && i >= 0 && !c.isNull(i)) c.getLong(i) else null
        }
    }.getOrNull()
    return ModelFile(
        open = {
            try {
                resolver.openInputStream(uri) ?: throw IOException()
            } catch (_: SecurityException) {
                throw IOException()
            }
        },
        size = size
    )
}
