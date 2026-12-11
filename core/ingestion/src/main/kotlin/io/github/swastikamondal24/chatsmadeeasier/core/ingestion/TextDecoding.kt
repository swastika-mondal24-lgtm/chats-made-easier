package io.github.swastikamondal24.chatsmadeeasier.core.ingestion

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.security.DigestInputStream
import java.security.MessageDigest

/**
 * Picks the transcript's encoding and builds strict decoders.
 *
 * Policy (review point 9 and 10):
 * - A byte-order mark decides: UTF-32 marks are checked before UTF-16 ones
 *   (FF FE 00 00 starts with FF FE) and refused; UTF-16 LE/BE and UTF-8 marks
 *   are accepted.
 * - No mark: strict UTF-8, which is what WhatsApp writes.
 * - Strict means `CodingErrorAction.REPORT`: one invalid byte stops the import
 *   with MALFORMED_TEXT. Replacing it with U+FFFD would keep the import going,
 *   but "98765<U+FFFD>43210" no longer looks like a phone number to the
 *   masking engine, so a damaged file could leak by accident.
 *
 * `InputStreamReader` keeps the decoder's state between reads, so a multi-byte
 * character split across two buffer reads decodes correctly (tested).
 */
internal object TextDecoding {
    sealed interface Choice {
        class Supported(val encoding: TextEncoding, val bomBytes: Int) : Choice
        data object Unsupported : Choice
    }

    fun hasUtf16Bom(head: ByteArray, length: Int): Boolean =
        length >= 2 && ((b(head, 0) == 0xFF && b(head, 1) == 0xFE) || (b(head, 0) == 0xFE && b(head, 1) == 0xFF))

    fun choose(head: ByteArray, length: Int): Choice {
        fun at(i: Int) = if (i < length) b(head, i) else -1
        return when {
            at(0) == 0xFF && at(1) == 0xFE && at(2) == 0x00 && at(3) == 0x00 -> Choice.Unsupported

            // UTF-32 LE
            at(0) == 0x00 && at(1) == 0x00 && at(2) == 0xFE && at(3) == 0xFF -> Choice.Unsupported

            // UTF-32 BE
            at(0) == 0xFF && at(1) == 0xFE -> Choice.Supported(TextEncoding.UTF_16LE, 2)

            at(0) == 0xFE && at(1) == 0xFF -> Choice.Supported(TextEncoding.UTF_16BE, 2)

            at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF -> Choice.Supported(TextEncoding.UTF_8, 3)

            else -> Choice.Supported(TextEncoding.UTF_8, 0)
        }
    }

    private fun b(head: ByteArray, i: Int) = head[i].toInt() and 0xFF

    private fun charset(e: TextEncoding): Charset = when (e) {
        TextEncoding.UTF_8 -> Charsets.UTF_8
        TextEncoding.UTF_16LE -> Charsets.UTF_16LE
        TextEncoding.UTF_16BE -> Charsets.UTF_16BE
    }

    /**
     * A strict reader over [stream] that skips [bomBytes] and hashes every byte
     * it reads (BOM included) into [digest]. The parser reads to the end, so
     * the digest covers the whole transcript when the reader is closed.
     */
    fun strictReader(stream: InputStream, choice: Choice.Supported, digest: MessageDigest): Reader {
        val hashing = DigestInputStream(stream, digest)
        repeat(choice.bomBytes) { hashing.read() }
        val decoder = charset(choice.encoding).newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return BufferedReader(InputStreamReader(hashing, decoder), 64 * 1024)
    }
}
