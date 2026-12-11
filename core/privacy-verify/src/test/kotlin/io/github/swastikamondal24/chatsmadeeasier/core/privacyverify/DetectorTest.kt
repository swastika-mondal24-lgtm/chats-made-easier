package io.github.swastikamondal24.chatsmadeeasier.core.privacyverify

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * One test per behaviour, readable as a specification. Each leak test plants a
 * value, scans, and checks both the decision and that a finding covers the
 * planted span (a finding somewhere else would not help the review screen).
 */
class DetectorTest {
    private val r = Random(6)
    private val s = scanner()

    private fun assertLeak(text: String, value: String, atLeast: Severity, reason: FindingReason? = null) {
        val result = s.scan(text)
        val at = text.indexOf(value)
        require(at >= 0) { "test bug: value not in text" }
        val f = result.covering(at, at + value.length)
        assertNotNull("no finding covers the value in: ${redact(text)} -> ${result.findings}", f)
        assertTrue("severity ${f!!.severity} < $atLeast for ${f.reason}", f.severity >= atLeast)
        if (reason != null) assertEquals(reason, f.reason)
        assertTrue("a $atLeast leak must not pass", atLeast < Severity.MEDIUM || result !is ScanResult.Passed)
    }

    private fun assertPasses(text: String) {
        val result = s.scan(text)
        assertTrue("expected Passed for [$text], got $result ${result.findings}", result is ScanResult.Passed)
    }

    private fun redact(t: String) = t.replace(Regex("[0-9]"), "#")

    // ---- numbers ----

    @Test fun `phone with spaces dots or brackets is critical`() {
        val m = Synth.mobile(r)
        for (v in listOf(
            Synth.grouped(m, " ", 5),
            Synth.grouped(m, ".", 5),
            "(" + m.take(3) + ") " + m.drop(3),
            "+91 " + m
        )) {
            assertLeak("call me on $v tonight", v.trimStart('+', '('), Severity.CRITICAL)
        }
    }

    @Test fun `card and twelve digit id are critical`() {
        val c = Synth.grouped(Synth.card(r), "-", 4, 4, 4)
        assertLeak("use $c", c, Severity.CRITICAL, FindingReason.CARD_SHAPE)
        val a = Synth.grouped(Synth.twelve(r), " ", 4, 4)
        assertLeak("my number $a", a, Severity.CRITICAL)
    }

    @Test fun `digits in other scripts and full-width are folded`() {
        val m = Synth.mobile(r)
        assertLeak("number " + Synth.inScript(m, '\u09E6'), Synth.inScript(m, '\u09E6'), Severity.CRITICAL)
        assertLeak("number " + Synth.inScript(m, '\uFF10'), Synth.inScript(m, '\uFF10'), Severity.CRITICAL)
    }

    @Test fun `zero width characters inside a number do not split it`() {
        val m = Synth.mobile(r)
        val v = m.take(5) + "\u200B" + m.drop(5)
        assertLeak("ping $v", v, Severity.CRITICAL)
    }

    @Test fun `look-alike letters inside a number are read as digits`() {
        val m = Synth.mobile(r)
        val v = m.take(6) + "o" + m.drop(7)
        assertLeak("call $v", v, Severity.HIGH, FindingReason.HOMOGLYPH_DIGITS)
    }

    @Test fun `short code after a credential word is critical`() {
        val otp = Synth.digits(r, 6)
        assertLeak("your otp is $otp do not share", otp, Severity.CRITICAL, FindingReason.DIGITS_IN_CONTEXT)
        val pin = Synth.digits(r, 4)
        assertLeak("atm pin $pin", pin, Severity.CRITICAL)
    }

    @Test fun `amounts dates times and years pass`() {
        assertPasses("paid 250000 for the course")
        assertPasses("rent is Rs 18500 per month")
        assertPasses("\u20B9 125000 transferred")
        assertPasses("budget 2,50,000 only")
        assertPasses("meet on 12-05-2024 at 10:30")
        assertPasses("the 2023-2024 session starts 2024-06-01")
        assertPasses("pin code area is fine, see you at 7")
        assertPasses("it costs 1500 rupees")
        assertPasses("150000/- final")
    }

    @Test fun `six digit number near pin code is a medium address finding`() {
        val pin = "7" + Synth.digits(r, 5)
        assertLeak("pincode $pin", pin, Severity.MEDIUM)
    }

    // ---- number words ----

    @Test fun `phone spelt out in English or Hinglish words is critical`() {
        val m = Synth.mobile(r)
        val en = Synth.inWords(m)
        assertLeak("its $en ok", en, Severity.CRITICAL, FindingReason.NUMBER_WORDS)
        val hi = Synth.inWords(m, hindi = true)
        // "do" at either end is trimmed, so check the middle of the sequence is covered.
        val result = s.scan("mera number $hi hai")
        assertTrue(result is ScanResult.Blocked)
    }

    @Test fun `double and triple count and mixed digits count`() {
        assertLeak(
            "nine eight double seven 6 five four three two one",
            "eight double seven 6 five four three two",
            Severity.CRITICAL
        )
    }

    @Test fun `ordinary sentences with number words pass`() {
        assertPasses("one or two people will come at five")
        assertPasses("do you have no idea")
        assertPasses("I need two three days")
    }

    // ---- shapes ----

    @Test fun `emails plain and obfuscated`() {
        val e = Synth.email(r)
        assertLeak("mail $e", e, Severity.CRITICAL, FindingReason.EMAIL_SHAPE)
        val o = "rahul.k (at) gmail (dot) com"
        assertLeak("write to $o", o, Severity.HIGH, FindingReason.OBFUSCATED_EMAIL)
        val o2 = "rahul.k at gmail dot com"
        assertLeak("write to $o2", o2, Severity.HIGH, FindingReason.OBFUSCATED_EMAIL)
    }

    @Test fun `payment handle and lower-case pan`() {
        val u = Synth.upi(r)
        assertLeak("send to $u", u, Severity.HIGH, FindingReason.PAYMENT_HANDLE_SHAPE)
        val p = Synth.pan(r).lowercase()
        assertLeak("pan $p", p, Severity.CRITICAL)
    }

    @Test fun `random keys and vendor prefixes are critical`() {
        val k = Synth.key(r)
        assertLeak("use $k for the api", k, Severity.CRITICAL, FindingReason.HIGH_ENTROPY_TOKEN)
        val gh = "gh" + "p_" + Synth.key(r)
        assertLeak("token $gh", gh, Severity.CRITICAL)
    }

    @Test fun `long ordinary words and repeated laughter are not keys`() {
        assertPasses("hahahahahahahahahahahahaha")
        assertPasses("internationalisation is a long word")
        assertPasses("Okkkkkkkkkkkkkkkkkkkk")
    }

    // ---- urls ----

    @Test fun `urls are judged by what is inside`() {
        val cases = listOf(
            "https://example.org/reset?token=" + Synth.key(r) to FindingReason.URL_SENSITIVE_PARAMETER,
            "https://example.org/x?%74oken=abc123" to FindingReason.URL_SENSITIVE_PARAMETER,
            "https://bob:hunter22" + Synth.AT + "example.org/" to FindingReason.URL_CREDENTIALS,
            "upi://pay?pa=x" + Synth.AT + "okfake&am=10" to FindingReason.URL_SENSITIVE_PARAMETER,
            "https://wa.me/91" + Synth.mobile(r) to FindingReason.WHATSAPP_PHONE_LINK,
            "https://chat.whatsapp.com/AbCdEf123" to FindingReason.INVITE_LINK,
            "https://docs.google.com/document/d/abc/edit" to FindingReason.CAPABILITY_LINK,
            "https://maps.google.com/?q=22.3149,87.3105" to FindingReason.LOCATION_LINK,
            "https://bit.ly/3abc" to FindingReason.SHORTENED_LINK
        )
        for ((url, reason) in cases) {
            val f = s.scan("see $url now").findings.firstOrNull { it.detectorId == "urls" }
            assertNotNull("no url finding for case $reason", f)
            assertEquals(reason, f!!.reason)
            assertTrue(f.severity >= Severity.MEDIUM)
        }
    }

    @Test fun `a bare domain is low and passes`() {
        assertPasses("I read it on wikipedia.org yesterday")
    }

    // ---- context ----

    @Test fun `leftover credential context`() {
        assertLeak("wifi password: tiger@home9", "tiger@home9", Severity.CRITICAL, FindingReason.CONTEXT_VALUE)
        assertLeak("password is sunshine", "sunshine", Severity.HIGH)
        assertPasses("I forgot my password again")
        assertPasses("otp aaya kya")
    }

    @Test fun `honorific names are medium`() {
        assertLeak("Mr Banerjee called", "Banerjee", Severity.MEDIUM, FindingReason.HONORIFIC_NAME)
        assertLeak("ask Rumpa di", "Rumpa", Severity.MEDIUM)
        assertPasses("Thank you sir")
        assertPasses("Hello ji")
    }

    // ---- known values ----

    @Test fun `known names match lower-case stretched and with Indic suffix`() {
        val known = KnownValues.Builder().addName("Rahul Sharma").addName("\u09B0\u09BF\u09AE\u09BF").build()
        val k = scanner(known)
        for (t in listOf("rahul sharma said", "RAHUUUL is late", "is rahul there")) {
            val result = k.scan(t)
            assertTrue("$t -> $result", result !is ScanResult.Passed)
        }
        val full = k.scan("rahul sharma said").findings.first()
        assertEquals(FindingReason.KNOWN_NAME_FULL, full.reason)
        assertEquals(Severity.CRITICAL, full.severity)
        val bengali = k.scan("\u09B0\u09BF\u09AE\u09BF\u09B0 \u09AC\u0987")
        assertTrue(bengali.findings.any { it.reason == FindingReason.KNOWN_NAME_PART })
    }

    @Test fun `known name that is a common word is low`() {
        val k = scanner(KnownValues.Builder().addName("Sunny").build())
        assertTrue(k.scan("what a sunny day") is ScanResult.Passed)
    }

    @Test fun `known numbers match in any format`() {
        val m = Synth.mobile(r)
        val k = scanner(KnownValues.Builder().addNumber("+91 $m").build())
        val v = Synth.grouped(m, "-", 3, 3, 2)
        val result = k.scan("try $v")
        assertEquals(FindingReason.KNOWN_VALUE, result.covering(4, 4 + v.length)?.reason)
    }

    @Test fun `known values never print`() {
        val k = KnownValues.Builder().addName("Rahul Sharma").addText(Synth.email(r)).build()
        assertTrue(!k.toString().contains("rahul", ignoreCase = true))
    }

    // ---- provenance ----

    @Test fun `trusted aliases are ignored, untrusted look-alikes are flagged`() {
        val text = "PHONE_1 and PHONE_2"
        val result = s.scan(text, listOf(AliasSpan(Alias("PHONE_1"), 0, 7)))
        assertEquals(1, result.findings.size)
        assertEquals(FindingReason.UNTRUSTED_PLACEHOLDER, result.findings[0].reason)
        assertEquals(12, result.findings[0].start)
    }

    @Test fun `alias metadata that does not match the text is flagged high`() {
        val result = s.scan("hello PERSON_1", listOf(AliasSpan(Alias("PERSON_1"), 0, 8)))
        assertTrue(result.findings.any { it.reason == FindingReason.ALIAS_METADATA_MISMATCH })
        assertTrue(result !is ScanResult.Passed)
    }

    @Test fun `an alias cannot glue a number together or hide one`() {
        val m = Synth.mobile(r)
        val text = "PHONE_1 " + m
        val result = s.scan(text, listOf(AliasSpan(Alias("PHONE_1"), 0, 7)))
        assertNotNull(result.covering(8, text.length))
    }

    // ---- cross-message ----

    @Test fun `number split across messages from one sender`() {
        val m = Synth.mobile(r)
        val conv = s.scanConversation(
            listOf(
                ScanMessage(1, "A", "my number"),
                ScanMessage(2, "A", m.take(5)),
                ScanMessage(3, "A", m.drop(5)),
                ScanMessage(4, "B", "ok")
            )
        )
        assertTrue(conv.completed)
        assertTrue(conv.results[1].second is ScanResult.Blocked)
        assertTrue(conv.results[2].second is ScanResult.Blocked)
        assertTrue(conv.results[3].second is ScanResult.Passed)
    }

    @Test fun `a short code answering a credential question`() {
        val conv = s.scanConversation(
            listOf(ScanMessage(1, "B", "otp kya hai?"), ScanMessage(2, "A", Synth.digits(r, 4)))
        )
        assertEquals(FindingReason.SPLIT_ACROSS_MESSAGES, conv.results[1].second.findings.single().reason)
    }

    @Test fun `two prices in a row are not joined`() {
        val conv = s.scanConversation(
            listOf(ScanMessage(1, "A", "how much?"), ScanMessage(2, "B", "4500"), ScanMessage(3, "B", "or 5200"))
        )
        assertEquals(3, conv.passed)
    }

    @Test fun `a finding never contains the matched text`() {
        val m = Synth.mobile(r)
        val f = s.scan("call $m").findings.single()
        assertTrue(!f.toString().contains(m))
        assertNull(
            PrivacyFinding::class.java.declaredFields.firstOrNull {
                it.type == String::class.java &&
                    it.name in setOf("text", "value", "match")
            }
        )
    }
}
