package io.github.swastikamondal24.chatsmadeeasier.core.privacyverify

import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Two generated corpora, both synthetic:
 * - leaks: every message hides one private value; the scanner must not let
 *   any of them pass, and a finding must overlap the planted span.
 * - clean: ordinary masked chat (aliases, amounts, dates, times, counts,
 *   Hinglish, Bengali, emoji); the share of messages that do not pass is the
 *   false-alarm rate.
 *
 * Both corpora were written by the same person who wrote the scanner, so
 * these numbers show the rules do what they claim, not how the scanner does
 * on real chats. Step 11's gate re-measures on the owner's own exports, on
 * the phone, without the data leaving it.
 */
class CorpusTest {
    private class Leak(val text: String, val start: Int, val end: Int, val kind: String)

    private val names = listOf("Banerjee", "Iyer", "Chatterjee", "Mehta", "Rumpa", "Tuktuki", "Gupta", "Bose")
    private val wrappers =
        listOf("%s", "bhai %s pe dekh", "here: %s", "%s \uD83D\uDC4D", "ok so %s, thanks", "%s\n", "(%s)")

    private fun leak(r: Random, kind: Int): Leak {
        val m = Synth.mobile(r)
        val (value, prefix, label) = when (kind) {
            0 -> Triple(Synth.grouped(m, " ", 5), "call ", "phone-spaced")

            1 -> Triple(Synth.grouped(m, ".", 3, 3), "", "phone-dotted")

            2 -> Triple("91 " + Synth.grouped(m, "-", 5), "+", "phone-intl")

            3 -> Triple(Synth.inScript(m, '\u0966'), "number ", "phone-devanagari")

            4 -> Triple(m.take(4) + "\u2060" + m.drop(4), "", "phone-invisible")

            5 -> Triple(m.take(5) + "O" + m.drop(6), "mob ", "phone-homoglyph")

            6 -> Triple(Synth.grouped(Synth.card(r), " ", 4, 4, 4), "card ", "card")

            7 -> Triple(Synth.grouped(Synth.twelve(r), "-", 4, 4), "", "twelve-digit")

            8 -> Triple(
                Synth.digits(r, 4 + r.nextInt(5)),
                listOf("otp is ", "OTP: ", "cvv ", "mpin ", "password ").random(r),
                "otp"
            )

            9 -> Triple(Synth.inWords(m), "", "phone-words")

            10 -> Triple(Synth.inWords(m, hindi = true), "", "phone-words-hindi")

            11 -> Triple(Synth.email(r), "mail ", "email")

            12 -> Triple("rahul" + r.nextInt(100) + " at gmail dot com", "", "email-obfuscated")

            13 -> Triple(Synth.upi(r), "gpay ", "upi")

            14 -> Triple(Synth.pan(r).let { if (r.nextBoolean()) it.lowercase() else it }, "", "pan")

            15 -> Triple(Synth.key(r), "key ", "api-key")

            16 -> Triple("https://example.org/login?session=" + Synth.key(r), "", "url-param")

            17 -> Triple("https://wa.me/91$m", "", "url-wa")

            18 -> Triple("https://chat.whatsapp.com/" + Synth.key(r).take(12), "", "url-invite")

            19 -> Triple("x" + Synth.key(r).take(10) + "#", "wifi password: ", "context-password")

            20 -> Triple(names.random(r), listOf("Mr ", "Mrs. ", "Dr ").random(r), "honorific")

            21 -> Triple("00" + Synth.digits(r, 9), "a/c no ", "account")

            else -> Triple("WB-" + Synth.digits(r, 13), "dl ", "letter-digit-id")
        }
        val wrapper = wrappers.random(r)
        val text = wrapper.format(prefix + value)
        val start = text.indexOf(value)
        return Leak(text, start, start + value.length, label)
    }

    @Test
    fun `every planted leak is caught`() {
        val r = Random(2026)
        val s = scanner()
        val misses = HashMap<String, Int>()
        val totals = HashMap<String, Int>()
        repeat(23 * 80) { i ->
            val l = leak(r, i % 23)
            totals.merge(l.kind, 1, Int::plus)
            val result = s.scan(l.text)
            val hit = result.findings.any { it.start < l.end && l.start < it.end && it.severity >= Severity.MEDIUM }
            if (result is ScanResult.Passed || !hit) {
                misses.merge(l.kind, 1, Int::plus)
                if (misses.getValue(l.kind) <=
                    2
                ) {
                    println("MISS ${l.kind}: ${l.text.replace(Regex("[0-9]"), "#")} -> ${result.findings}")
                }
            }
        }
        val total = totals.values.sum()
        val missed = misses.values.sum()
        println(
            "Leak corpus: ${total - missed}/$total caught (${"%.4f".format(
                (total - missed).toDouble() / total
            )}); misses by kind: $misses"
        )
        assertEquals("missed leaks: $misses", 0, missed)
    }

    private fun clean(r: Random): Pair<String, List<AliasSpan>> {
        val time = "${1 + r.nextInt(12)}:${listOf("00", "15", "30", "45").random(r)}"
        val amount = listOf(
            "Rs ${100 + r.nextInt(90000)}",
            "\u20B9${r.nextInt(5000)}",
            "${r.nextInt(900) + 100} rupees",
            "paid ${r.nextInt(300000)}",
            "${r.nextInt(50)}k"
        ).random(r)
        val date = "${1 + r.nextInt(28)}-${1 + r.nextInt(12)}-20${20 + r.nextInt(7)}"
        val small = r.nextInt(60)
        val other = r.nextInt(60)
        val year = 2000 + r.nextInt(26)
        // One template per line: easy to add a case that should never be flagged.
        val templates = listOf(
            "kal $time baje milte hai",
            "ok done 👍",
            "reached home",
            "bhai $small log aa rahe",
            "$amount transfer kar diya",
            "meeting on $date",
            "class at $time, room $small",
            "Happy birthday {A}!! 🎂",
            "{A} ko bol dena",
            "call {A} please",
            "lol 😂😂",
            "haha ok",
            "kitna hua? $amount",
            "train $time ki hai, platform ${small % 10}",
            "order delivered",
            "Thank you sir",
            "Good morning ji",
            "আমি কাল যাব",
            "score was $small-$other",
            "the 2023-24 batch",
            "Okkkkk",
            "hmm",
            "what time?",
            "sem ${small % 8 + 1} results out",
            "CGPA 8.$other",
            "$small% battery left",
            "{A}: aaj nahi",
            "send the pdf",
            "ppt ready?",
            "check mail",
            "otp aaya?",
            "password bhool gaya",
            "pin kar do message",
            "gpay kar diya",
            "account mein paise aaye",
            "card swipe nahi hua",
            "address bhejo",
            "{A} and {A} are coming at $time",
            "my number is {A}",
            "mail me at {A}",
            "one or two people",
            "I need two three days",
            "do you know no one cares",
            "ye lo {A} ka link",
            "it was $year when we met",
            "budget ${small % 9},50,000 only",
            "chal ${small}0 min mein aata hu",
            "हाँ ठीक है",
            "ETA $small mins",
            "{A} da will come",
            "see you at the station",
            "$amount ka bill aaya",
            "flight at $time on $date",
            "I got 9${other % 10}/100",
            "Sure, will do!"
        )
        val template = templates.random(r)
        val aliases = ArrayList<AliasSpan>()
        val out = StringBuilder()
        var i = 0
        while (i < template.length) {
            if (template.startsWith("{A}", i)) {
                val alias = Alias(listOf("PERSON", "PHONE", "EMAIL", "URL").random(r) + "_" + (1 + r.nextInt(30)))
                aliases += AliasSpan(alias, out.length, out.length + alias.value.length)
                out.append(alias.value)
                i += 3
            } else {
                out.append(template[i])
                i++
            }
        }
        return out.toString() to aliases
    }

    @Test
    fun `clean masked chat rarely needs review`() {
        val r = Random(11)
        val s = scanner()
        val n = 5000
        var flagged = 0
        val examples = HashMap<FindingReason, Int>()
        repeat(n) {
            val (text, aliases) = clean(r)
            val result = s.scan(text, aliases)
            if (result !is ScanResult.Passed) {
                flagged++
                val reason = result.findings.maxBy { it.severity }.reason
                if (examples.merge(reason, 1, Int::plus) == 1) println("FLAGGED [$text] -> ${result.findings}")
            }
        }
        val rate = flagged.toDouble() / n
        println("Clean corpus: $flagged/$n flagged (${"%.4f".format(rate)}); by reason: $examples")
        assertTrue("false-alarm rate $rate is above 1%", rate <= 0.01)
    }
}
