package io.github.swastikamondal24.chatsmadeeasier.core.ingestion

/**
 * Container check: is this a ZIP, plausible text, or something else? Text has
 * no signature, so "plausible text" only means "not a known binary format and
 * no NUL bytes in the first block". Whether it is a WhatsApp chat is decided
 * later, by the parser and [StructureCheck] (semantic validation).
 */
internal object SourceSniffer {
    const val PROBE_BYTES = 8192

    enum class Kind { ZIP, EMPTY_ZIP, TEXT, BINARY }

    fun classify(head: ByteArray, length: Int): Kind {
        fun at(i: Int) = if (i < length) head[i].toInt() and 0xFF else -1
        fun starts(vararg b: Int) = b.indices.all { at(it) == b[it] }
        return when {
            starts(0x50, 0x4B, 0x03, 0x04) -> Kind.ZIP

            starts(0x50, 0x4B, 0x05, 0x06) -> Kind.EMPTY_ZIP

            // Spanned or other ZIP variants that java.util.zip cannot read are binary to us.
            starts(0x50, 0x4B) -> Kind.BINARY

            starts(0x25, 0x50, 0x44, 0x46) -> Kind.BINARY

            // %PDF
            starts(0x89, 0x50, 0x4E, 0x47) -> Kind.BINARY

            // PNG
            starts(0xFF, 0xD8, 0xFF) -> Kind.BINARY

            // JPEG
            starts(0x47, 0x49, 0x46, 0x38) -> Kind.BINARY

            // GIF
            starts(0x52, 0x61, 0x72, 0x21) -> Kind.BINARY

            // RAR
            starts(0x37, 0x7A, 0xBC, 0xAF) -> Kind.BINARY

            // 7z
            starts(0x1F, 0x8B) -> Kind.BINARY

            // gzip
            starts(0x4F, 0x67, 0x67, 0x53) -> Kind.BINARY

            // Ogg (voice notes)
            at(4) == 0x66 && at(5) == 0x74 && at(6) == 0x79 && at(7) == 0x70 -> Kind.BINARY

            // MP4 "ftyp"
            hasNul(head, length) && !TextDecoding.hasUtf16Bom(head, length) -> Kind.BINARY

            else -> Kind.TEXT
        }
    }

    private fun hasNul(head: ByteArray, length: Int): Boolean {
        for (i in 0 until length) if (head[i].toInt() == 0) return true
        return false
    }
}
