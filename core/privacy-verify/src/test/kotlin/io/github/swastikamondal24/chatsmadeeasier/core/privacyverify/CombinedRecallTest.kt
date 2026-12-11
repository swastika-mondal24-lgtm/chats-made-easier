package io.github.swastikamondal24.chatsmadeeasier.core.privacyverify

import io.github.swastikamondal24.chatsmadeeasier.core.model.ChatId
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.MaskResult
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.ParticipantDirectory
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.PiiType
import io.github.swastikamondal24.chatsmadeeasier.core.privacy.PrivacySession
import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Measures what the second layer adds: the step 5 engine masks each message
 * first, then this scanner checks what is left.
 *
 * - R1: share of planted values the engine masked.
 * - R2: share of the engine's misses the scanner flagged (not Passed, and a
 *   finding overlaps the leftover value).
 * - combined: masked or flagged.
 *
 * The corpus is built from evasions that the step 5 design names as known
 * limits or that the step 6 review raised (number words, look-alike digits,
 * lower-case or stretched names, obfuscated emails, link contents, leftover
 * credential context), plus ordinary leaks the engine should catch.
 *
 * This test is the only place the two engines meet, and only in test code
 * (`testImplementation(project(":core:privacy"))`): it also shows how step 7
 * will build KnownValues from the engine's tag map.
 */
class CombinedRecallTest {
    private class Planted(val raw: String, val value: String, val kind: String)

    private fun corpus(r: Random): List<Planted> {
        val out = ArrayList<Planted>()
        repeat(40) {
            val m = Synth.mobile(r)
            fun add(kind: String, value: String, template: String) =
                out.add(Planted(template.replace("{v}", value), value, kind))
            // Ordinary: the engine should mask these.
            add("phone", Synth.grouped(m, " ", 5), "call {v} tonight")
            add("email", Synth.email(r), "mail {v}")
            add("name-capitalised", "Rahul", "{v} is late again")
            // Evasions.
            add("phone-words", Synth.inWords(m), "number is {v}")
            add("phone-words-hindi", Synth.inWords(m, hindi = true), "mera number {v} hai")
            add("phone-homoglyph", m.take(5) + "o" + m.drop(6), "call {v}")
            add("name-lowercase", "rahul", "{v} bola kal aayega")
            add("name-stretched", "Rahuuul", "{v} kahan hai")
            add("name-surname-lowercase", "rahul sharma", "{v} ne bola")
            add("email-obfuscated", "priya" + r.nextInt(99) + " at gmail dot com", "write to {v}")
            add("url-token", "example.org/reset?token=" + Synth.key(r), "open {v}")
            add("password-context", "Tiger" + r.nextInt(99) + "home", "wifi password is {v}")
            add("otp-context", Synth.digits(r, 6), "otp is {v}, don't share")
            add("pan-lowercase", Synth.pan(r).lowercase(), "pan {v}")
            add("honorific-unknown", "Banerjee", "Mr {v} called")
        }
        return out
    }

    /** Step 7's adapter, written here because only tests may see both modules. */
    private fun knownValues(session: PrivacySession, senders: List<String>): KnownValues {
        val b = KnownValues.Builder()
        senders.forEach { b.addName(it) }
        for ((_, e) in session.tagMap().entries) {
            when (e.type) {
                PiiType.PERSON -> b.addName(e.display)
                PiiType.EMAIL, PiiType.UPI, PiiType.HANDLE, PiiType.URL -> b.addText(e.display)
                else -> if (e.display.count { it.isDigit() } >= 6) b.addNumber(e.display)
            }
        }
        return b.build()
    }

    @Test
    fun `second layer recovers the engine's misses`() {
        val senders = listOf("Rahul Sharma", "Priya Das")
        val session = PrivacySession(ChatId.random(), ParticipantDirectory.build(senders, emptyMap(), emptyList()))
        val planted = corpus(Random(42))
        val masked: List<MaskResult> = planted.map { session.maskText(it.raw) }
        val scanner = ResidualPiiScanner(knownValues(session, senders))

        val byKind = LinkedHashMap<String, IntArray>() // total, maskedByEngine, flaggedByScanner
        for ((p, m) in planted.zip(masked)) {
            val counts = byKind.getOrPut(p.kind) { IntArray(3) }
            counts[0]++
            val at = m.text.indexOf(p.value)
            if (at < 0) {
                counts[1]++
                continue
            }
            val aliases = m.spans.map { AliasSpan(it.alias, it.outputStart, it.outputEnd) }
            val result = scanner.scan(m.text, aliases)
            val overlaps = result.findings.any { it.start < at + p.value.length && at < it.end }
            if (result !is ScanResult.Passed && overlaps) counts[2]++
        }
        val total = byKind.values.sumOf { it[0] }
        val engine = byKind.values.sumOf { it[1] }
        val scannerOnMisses = byKind.values.sumOf { it[2] }
        val misses = total - engine
        println("%-24s %6s %6s %8s".format("kind", "total", "engine", "scanner"))
        for ((k, c) in byKind) println("%-24s %6d %6d %8d".format(k, c[0], c[1], c[2]))
        val r1 = engine.toDouble() / total
        val r2 = if (misses == 0) 1.0 else scannerOnMisses.toDouble() / misses
        val combined = (engine + scannerOnMisses).toDouble() / total
        println("R1 (engine) = %.4f, R2 (scanner on misses) = %.4f, combined = %.4f".format(r1, r2, combined))
        assertTrue("the corpus must contain engine misses, or it measures nothing", misses > 0)
        assertTrue("combined recall $combined below 1.0 on the evasion corpus", combined >= 1.0)
    }
}
