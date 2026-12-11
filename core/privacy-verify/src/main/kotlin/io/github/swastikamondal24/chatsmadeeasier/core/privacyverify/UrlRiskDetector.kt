package io.github.swastikamondal24.chatsmadeeasier.core.privacyverify

/**
 * Looks inside links instead of only noticing that a link exists. The first
 * engine masks every URL it finds, so a link here means it was missed, and how
 * risky it is depends on what is inside:
 *
 * - user:password@host, or a query/fragment parameter named like a secret
 *   (token, key, password, otp, sig, auth, session...): CRITICAL.
 * - upi:// payment links and wa.me/<number> links (which carry a phone number): CRITICAL.
 * - WhatsApp group invites, payment pages, share links to documents or
 *   meetings (anyone holding the link can open it), map links with
 *   coordinates: HIGH.
 * - Link shorteners: MEDIUM. We never follow links (no network, ADR 0007),
 *   so the destination is unknown and a person should look.
 * - Any other link with a path or query: MEDIUM; a bare domain ("google.com"): LOW.
 *
 * Percent-encoding is decoded once, within the link's length cap, so
 * "%74oken=" is seen as "token=". Deeper decoding is out of scope (ADR 0011).
 */
internal object UrlRiskDetector : ResidualDetector {
    override val id = "urls"

    private const val MAX_URL = 2048
    private val TLDS = "com|in|org|net|io|co|me|ly|gl|gd|app|dev|xyz|info|biz|link|page|to|gy|us|uk|ai|ms|" +
        "site|online|store|shop"
    private val SCHEMED = Regex("(?i)(?<![A-Za-z0-9@.])(?:(?:https?|upi|intent|ftp)://|www\\.)[^\\s<>\"']{1,$MAX_URL}")
    private val BARE = Regex(
        "(?i)(?<![A-Za-z0-9@.\\-/_])(?:[a-z0-9\\-]{1,63}\\.){1,5}(?:$TLDS)(?![A-Za-z0-9\\-])(?:/[^\\s<>\"']{0,$MAX_URL})?"
    )

    private val SENSITIVE_PARAMS = setOf(
        "token", "access_token", "id_token", "refresh_token", "auth", "authorization", "key", "apikey", "api_key",
        "secret", "client_secret", "password", "passwd", "pwd", "pass", "otp", "code", "sig", "signature",
        "session", "sessionid", "sid", "jwt", "x-amz-signature", "x-amz-credential", "phone", "mobile", "email", "pa"
    )
    private val SHORTENERS = setOf(
        "bit.ly", "tinyurl.com", "t.co", "goo.gl", "is.gd", "cutt.ly", "rb.gy", "ow.ly", "shorturl.at", "tiny.cc",
        "s.id"
    )
    private val PAYMENT_HOSTS = setOf(
        "rzp.io", "razorpay.me", "paytm.me", "p.paytm.me", "phon.pe", "pay.google.com", "paypal.me", "buy.stripe.com",
        "upi.link", "gpay.app.goo.gl", "imjo.in", "instamojo.com"
    )
    private val CAPABILITY_HOSTS = setOf(
        "docs.google.com", "drive.google.com", "forms.gle", "photos.app.goo.gl", "dropbox.com", "www.dropbox.com",
        "1drv.ms", "onedrive.live.com", "we.tl", "wetransfer.com", "meet.google.com", "zoom.us", "teams.microsoft.com",
        "icloud.com", "www.icloud.com", "notion.so"
    )
    private val MAP_HOSTS =
        setOf("maps.google.com", "maps.app.goo.gl", "goo.gl", "google.com", "www.google.com", "maps.apple.com")
    private val COORDINATES = Regex("-?[0-9]{1,2}\\.[0-9]{3,8},\\s?-?[0-9]{1,3}\\.[0-9]{3,8}")

    override fun detect(text: ScanText): List<Hit> {
        if (!text.hasDot && "://" !in text.folded) return emptyList()
        val f = text.folded
        val hits = ArrayList<Hit>()
        val taken = ArrayList<IntRange>()
        for (m in SCHEMED.findAll(f)) {
            val end = trimEnd(f, m.range.first, m.range.last + 1)
            analyse(f.substring(m.range.first, end), schemed = true)?.let { (sev, cat, reason) ->
                // Confidence above the email shape's, so "user:pass@host" is reported as a credential link.
                hits += Hit(cat, sev, m.range.first, end, if (sev == Severity.CRITICAL) 0.97 else 0.85, reason)
            }
            taken += m.range.first until end
        }
        for (m in BARE.findAll(f)) {
            if (taken.any { m.range.first in it }) continue
            val end = trimEnd(f, m.range.first, m.range.last + 1)
            analyse(f.substring(m.range.first, end), schemed = false)?.let { (sev, cat, reason) ->
                hits += Hit(cat, sev, m.range.first, end, 0.7, reason)
            }
        }
        return hits
    }

    private fun trimEnd(f: String, start: Int, end: Int): Int {
        var e = end
        while (e > start + 1 && f[e - 1] in ".,!?;:)]}'\"") e--
        return e
    }

    private data class Verdict(val severity: Severity, val category: FindingCategory, val reason: FindingReason)

    private fun analyse(url: String, schemed: Boolean): Verdict? {
        val lower = url.lowercase()
        val scheme = lower.substringBefore("://", "")
        val rest = if (scheme.isEmpty()) url else url.substring(scheme.length + 3)
        val authority = rest.takeWhile { it != '/' && it != '?' && it != '#' }
        val host = authority.substringAfterLast('@').substringBefore(':').lowercase()
        val afterAuthority = rest.substring(authority.length)
        val path = afterAuthority.takeWhile { it != '?' && it != '#' }
        val query = afterAuthority.substringAfter('?', "").substringBefore('#')
        val fragment = afterAuthority.substringAfter('#', "")
        val params = (query.split('&') + fragment.split('&'))
            .filter { '=' in it }
            .map { percentDecode(it.substringBefore('=')).lowercase() to it.substringAfter('=') }

        return when {
            '@' in authority && ':' in authority.substringBefore('@') ->
                Verdict(Severity.CRITICAL, FindingCategory.CREDENTIAL, FindingReason.URL_CREDENTIALS)

            params.any { (name, value) -> name in SENSITIVE_PARAMS && value.isNotEmpty() } ->
                Verdict(Severity.CRITICAL, FindingCategory.CREDENTIAL, FindingReason.URL_SENSITIVE_PARAMETER)

            scheme == "upi" -> Verdict(Severity.CRITICAL, FindingCategory.PAYMENT, FindingReason.PAYMENT_LINK)

            host == "wa.me" && path.trim('/').let { p -> p.length >= 8 && p.all { it.isDigit() } } ->
                Verdict(Severity.CRITICAL, FindingCategory.PHONE, FindingReason.WHATSAPP_PHONE_LINK)

            host == "chat.whatsapp.com" -> Verdict(Severity.HIGH, FindingCategory.URL, FindingReason.INVITE_LINK)

            host in PAYMENT_HOSTS -> Verdict(Severity.HIGH, FindingCategory.PAYMENT, FindingReason.PAYMENT_LINK)

            host in CAPABILITY_HOSTS && path.length > 1 ->
                Verdict(Severity.HIGH, FindingCategory.URL, FindingReason.CAPABILITY_LINK)

            host in MAP_HOSTS && (COORDINATES.containsMatchIn(percentDecode(url)) || host == "maps.app.goo.gl") ->
                Verdict(Severity.HIGH, FindingCategory.LOCATION, FindingReason.LOCATION_LINK)

            host in SHORTENERS -> Verdict(Severity.MEDIUM, FindingCategory.URL, FindingReason.SHORTENED_LINK)

            path.length > 1 || query.isNotEmpty() || schemed ->
                Verdict(Severity.MEDIUM, FindingCategory.URL, FindingReason.UNMASKED_URL)

            else -> Verdict(Severity.LOW, FindingCategory.URL, FindingReason.UNMASKED_URL)
        }
    }

    /** One pass of %XX decoding. Invalid escapes are left as they are. */
    internal fun percentDecode(s: String): String {
        if ('%' !in s) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (v != null) {
                    out.append(v.toChar())
                    i += 3
                    continue
                }
            }
            out.append(c)
            i++
        }
        return out.toString()
    }
}
