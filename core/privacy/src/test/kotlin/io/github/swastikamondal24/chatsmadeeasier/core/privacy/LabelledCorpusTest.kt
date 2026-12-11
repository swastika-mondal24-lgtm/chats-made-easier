package io.github.swastikamondal24.chatsmadeeasier.core.privacy

import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Measures recall and precision per category on a generated, labelled corpus.
 *
 * Each template has slots like {PHONE}. The generator fills them with synthetic
 * values in varied formats and records where each value landed. Then:
 * - recall: the share of labelled values completely covered by a mask of any type
 *   (any type, because what matters for privacy is that the value is hidden);
 * - precision: the share of masked spans that overlap a labelled value.
 *
 * Caveat, stated plainly: the templates and the detectors were written by the same
 * author, so these numbers show the rules do what they intend, not how they do on
 * real chats. They are a regression floor, not a quality claim.
 */
class LabelledCorpusTest {
    private class Label(val type: PiiType, val start: Int, val end: Int)

    private class Sample(val text: String, val labels: List<Label>)

    private val templates = listOf(
        "call me on {PHONE} after 6",
        "{PERSON} said the number is {PHONE}",
        "mail {EMAIL} the 3 files by 20/12/2026",
        "pay to {UPI} for the \u20B9450 tickets",
        "aadhaar {AADHAAR} for the form",
        "card {CARD} exp {CARD_EXPIRY}",
        "my PAN {PAN} please keep it",
        "otp is {OTP}, dont share",
        "the wifi password is {SECRET} ok",
        "acct no {BANK_ACCOUNT} ifsc {IFSC}",
        "UTR {TRANSACTION_REF} for 1,200",
        "dob {DATE_OF_BIRTH} as per records",
        "link {URL} opens at 10:30",
        "passport {PASSPORT} expires next year",
        "voter id {VOTER_ID}",
        "dl {DRIVING_LICENCE} renewed",
        "car {VEHICLE} parked at gate 2",
        "location {GPS}",
        "address: flat {ADDRESS}, pin {ADDRESS}",
        "ping {PERSON} on {HANDLE}",
        "roll no {ID_NUMBER} in section B",
        "token: {API_KEY}",
        "meeting moved to 3 pm on 14/04, bring 2 copies",
        "version 2.10.3 is out, 15% off till Sunday",
        "we were 12 people and paid \u20B91,20,000 total"
    )

    private val people = listOf("Asha Rao", "Kabir Sen", "Meera Iyer", "Dev Malhotra")

    private fun value(type: PiiType, r: Random): String = when (type) {
        PiiType.PHONE -> when (r.nextInt(4)) {
            0 -> Synthetic.mobile(r)
            1 -> "+91 " + Synthetic.grouped(Synthetic.mobile(r), 5)
            2 -> "0" + Synthetic.grouped(Synthetic.mobile(r), 3, 3, separator = "-")
            else -> Synthetic.inScript(Synthetic.mobile(r), '\u0966')
        }

        PiiType.PERSON -> people.random(r).let { if (r.nextBoolean()) it else it.substringBefore(' ') }

        PiiType.EMAIL -> "user" + r.nextInt(1000) + "@example.com"

        PiiType.UPI -> "pay" + r.nextInt(1000) + "@" + listOf("okaxis", "ybl", "paytm").random(r)

        PiiType.AADHAAR -> Synthetic.grouped(Synthetic.aadhaar(r), 4, 4)

        PiiType.CARD -> Synthetic.grouped(Synthetic.card(r), 4, 4, 4)

        PiiType.CARD_EXPIRY -> "%02d/%02d".format(1 + r.nextInt(12), 26 + r.nextInt(8))

        PiiType.PAN -> Synthetic.pan(r)

        PiiType.OTP -> Synthetic.digits(r, 6)

        PiiType.SECRET -> "Blue" + Synthetic.digits(r, 3) + "!x"

        PiiType.BANK_ACCOUNT -> "3" + Synthetic.digits(r, 10)

        PiiType.IFSC -> Synthetic.letters(r, 4) + "0" + Synthetic.digits(r, 6)

        PiiType.TRANSACTION_REF -> Synthetic.digits(r, 12)

        PiiType.DATE_OF_BIRTH -> "%02d/%02d/%d".format(1 + r.nextInt(28), 1 + r.nextInt(12), 1980 + r.nextInt(25))

        PiiType.URL -> "https://example.com/r/" + Synthetic.letters(r, 6).lowercase()

        PiiType.PASSPORT -> "K" + (1 + r.nextInt(9)) + Synthetic.digits(r, 6)

        PiiType.VOTER_ID -> Synthetic.letters(r, 3) + Synthetic.digits(r, 7)

        PiiType.DRIVING_LICENCE -> "WB" + Synthetic.digits(r, 2) + "20" + Synthetic.digits(r, 2) +
            Synthetic.digits(r, 7)

        PiiType.VEHICLE -> "WB " + Synthetic.digits(r, 2) + " " + Synthetic.letters(r, 2) + " " + Synthetic.digits(r, 4)

        PiiType.GPS -> "22.5" + Synthetic.digits(r, 4) + ", 88.3" + Synthetic.digits(r, 4)

        PiiType.ADDRESS -> error("generated in context")

        PiiType.HANDLE -> "@user_" + Synthetic.letters(r, 5).lowercase()

        PiiType.ID_NUMBER -> "21EC" + Synthetic.digits(r, 5)

        PiiType.API_KEY -> "sk-" + "test" + Synthetic.letters(r, 24)

        else -> error("no generator for $type")
    }

    private fun generate(template: String, r: Random): Sample {
        val out = StringBuilder()
        val labels = ArrayList<Label>()
        var i = 0
        while (i < template.length) {
            val open = template.indexOf('{', i)
            if (open < 0) {
                out.append(template, i, template.length)
                break
            }
            out.append(template, i, open)
            val close = template.indexOf('}', open)
            val type = PiiType.valueOf(template.substring(open + 1, close))
            // An address slot after "pin" is a PIN code; otherwise it is a flat or house number.
            val v = when {
                type != PiiType.ADDRESS -> value(type, r)
                out.endsWith("pin ") -> "70" + Synthetic.digits(r, 4)
                else -> (1 + r.nextInt(99)).toString() + Synthetic.letters(r, 1)
            }
            labels += Label(type, out.length, out.length + v.length)
            out.append(v)
            i = close + 1
        }
        return Sample(out.toString(), labels)
    }

    @Test
    fun recallAndPrecisionPerCategory() {
        val r = Random(2026)
        val tp = HashMap<PiiType, Int>()
        val fn = HashMap<PiiType, Int>()
        var spans = 0
        var falsePositives = 0
        val failures = ArrayList<String>()
        repeat(80) {
            val s = session(*people.toTypedArray())
            for (template in templates) {
                val sample = generate(template, r)
                val result = s.maskText(sample.text)
                for (label in sample.labels) {
                    val covered = result.spans.any { it.start <= label.start && it.end >= label.end }
                    if (covered) {
                        tp.merge(label.type, 1, Int::plus)
                    } else {
                        fn.merge(label.type, 1, Int::plus)
                        if (failures.size < 10) failures += "${label.type} missed in template: $template"
                    }
                }
                for (span in result.spans) {
                    spans++
                    if (sample.labels.none { span.start < it.end && it.start < span.end }) {
                        falsePositives++
                        if (failures.size < 10) failures += "${span.type} false positive in template: $template"
                    }
                }
            }
        }
        val types = (tp.keys + fn.keys).sortedBy { it.name }
        for (t in types) {
            val total = (tp[t] ?: 0) + (fn[t] ?: 0)
            println("recall %-16s %5.1f%% of %d".format(t.name, 100.0 * (tp[t] ?: 0) / total, total))
        }
        val totalTp = tp.values.sum()
        val recall = totalTp.toDouble() / (totalTp + fn.values.sum())
        val precision = 1.0 - falsePositives.toDouble() / spans
        println("overall recall %.4f, precision %.4f over %d spans".format(recall, precision, spans))
        assertTrue("recall $recall below 0.995: $failures", recall >= 0.995)
        assertTrue("precision $precision below 0.98: $failures", precision >= 0.98)
        for (t in types) {
            assertTrue("$t recall below 0.99: $failures", (tp[t] ?: 0) >= 0.99 * ((tp[t] ?: 0) + (fn[t] ?: 0)))
        }
    }
}
