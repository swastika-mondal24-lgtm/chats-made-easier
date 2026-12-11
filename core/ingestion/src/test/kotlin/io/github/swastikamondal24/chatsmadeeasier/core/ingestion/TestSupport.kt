package io.github.swastikamondal24.chatsmadeeasier.core.ingestion

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.random.Random

/** Builds synthetic chats, archives and sources at run time. Nothing here is a real chat. */
object TestSupport {
    val chatsDir = File(requireNotNull(System.getProperty("fixturesDir")) { "fixturesDir not set" }, "chats")

    fun fixture(name: String): ByteArray = File(chatsDir, name).readBytes()

    /**
     * An Android-style chat. Headers are formatted here, never written out in
     * the source (the privacy guard rejects files with many export headers).
     */
    fun chat(lines: List<Pair<String, String>>, dayStart: Int = 13): String = buildString {
        lines.forEachIndexed { i, (sender, text) ->
            val minute = i % 60
            val hour = (i / 60) % 24
            val day = dayStart + (i / 1440) % 15
            append("%02d/04/2026, %02d:%02d - %s: %s\n".format(day, hour, minute, sender, text))
        }
    }

    fun simpleChat(n: Int = 6, a: String = "Asha Rao", b: String = "Ravi Kumar"): String =
        chat(List(n) { i -> (if (i % 2 == 0) a else b) to "message number ${i + 1}, see you at the station" })

    /** Prefix code points for a 10-digit mobile without writing one out. */
    fun mobile(r: Random): String = (6 + r.nextInt(4)).toString() + List(9) { r.nextInt(10) }.joinToString("")

    fun zip(vararg entries: Pair<String, ByteArray>, stored: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for ((name, bytes) in entries) {
                val e = ZipEntry(name)
                if (stored) {
                    e.method = ZipEntry.STORED
                    e.size = bytes.size.toLong()
                    e.crc = CRC32().apply { update(bytes) }.value
                }
                z.putNextEntry(e)
                z.write(bytes)
                z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    class Bytes(private val bytes: ByteArray, override val reopenable: Boolean = true, private val chunk: Int = 0) :
        ImportSource {
        var opens = 0

        override fun open(): InputStream {
            opens++
            val base = ByteArrayInputStream(bytes)
            if (chunk <= 0) return base
            // Hands out at most `chunk` bytes per read, to split multi-byte characters across reads.
            return object : InputStream() {
                override fun read(): Int = base.read()

                override fun read(b: ByteArray, off: Int, len: Int): Int = base.read(b, off, minOf(len, chunk))
            }
        }
    }

    /** Returns [first] for the first [switchAfter] opens, then [second]. */
    class Changing(private val first: ByteArray, private val second: ByteArray, private val switchAfter: Int) :
        ImportSource {
        private var opens = 0
        override val reopenable = true

        override fun open(): InputStream = ByteArrayInputStream(if (++opens <= switchAfter) first else second)
    }

    class Failing(private val afterOpens: Int) : ImportSource {
        private var opens = 0
        override val reopenable = true

        override fun open(): InputStream {
            if (++opens > afterOpens) throw IOException("provider gone")
            return ByteArrayInputStream(simpleChat().toByteArray())
        }
    }

    fun text(s: String) = Bytes(s.toByteArray(Charsets.UTF_8))
}
