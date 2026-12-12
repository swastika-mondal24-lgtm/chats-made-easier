package io.github.swastikamondal24.chatsmadeeasier.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.DisplayRisk
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.LocalDisplay
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.OriginalText
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias

/*
 * Builds the styled text of a message for the three views. Display only: the
 * input strings are never changed, and nothing built here goes anywhere but
 * the screen.
 *
 * An AnnotatedString is text plus styled ranges (like HTML spans). Aliases are
 * LinkAnnotation.Clickable ranges, so tapping PERSON_1 opens its detail card
 * and TalkBack announces it as a link. Real web links in messages are NOT made
 * clickable: a message could contain a malicious link.
 */

/** Colours for message text, passed in so these functions need no Compose context. */
class TextColors(
    val aliasText: Color,
    val aliasBackground: Color,
    val revealed: Color,
    val hidden: Color,
    val highlight: Color
)

private val ALIAS_TOKEN = Regex("\\b[A-Z]+_[1-9][0-9]{0,5}\\b")
const val HIDDEN_MARK = "\u2022\u2022\u2022\u2022\u2022\u2022"

/**
 * Masked text with tappable aliases. With [revealAll], names and contact details
 * show their value instead; secrets only when in [revealed] (tapped one by one).
 */
fun maskedText(
    text: String,
    display: LocalDisplay,
    revealAll: Boolean,
    revealed: Set<Alias>,
    colors: TextColors,
    onAlias: (Alias) -> Unit
): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    for (m in ALIAS_TOKEN.findAll(text)) {
        val alias = runCatching { Alias(m.value) }.getOrNull() ?: continue
        val value = display.reveal(alias) ?: continue // not one of ours: plain text
        append(text.substring(cursor, m.range.first))
        val show = alias in revealed || (revealAll && value.risk != DisplayRisk.SECRET)
        val style = if (show) {
            SpanStyle(color = colors.revealed, fontWeight = FontWeight.Medium)
        } else {
            SpanStyle(color = colors.aliasText, background = colors.aliasBackground, fontWeight = FontWeight.SemiBold)
        }
        withLink(LinkAnnotation.Clickable(alias.value, TextLinkStyles(style)) { onAlias(alias) }) {
            append(if (show) value.value else alias.value)
        }
        cursor = m.range.last + 1
    }
    append(text.substring(cursor))
}

/** Original text, with secret ranges drawn as dots unless the message was uncovered. */
fun originalText(original: OriginalText, uncovered: Boolean, colors: TextColors): AnnotatedString =
    buildAnnotatedString {
        val text = original.text
        var cursor = 0
        for (r in original.secretRanges.sortedBy { it.first }) {
            if (r.first < cursor || r.last >= text.length) continue
            append(text.substring(cursor, r.first))
            if (uncovered) {
                withStyle(SpanStyle(color = colors.revealed)) { append(text.substring(r.first, r.last + 1)) }
            } else {
                withStyle(SpanStyle(color = colors.hidden)) { append(HIDDEN_MARK) }
            }
            cursor = r.last + 1
        }
        append(text.substring(cursor))
    }

/**
 * Masked text with one finding highlighted (review screen). A finding that may
 * be a secret is drawn as dots until [showSecret].
 */
fun findingText(
    text: String,
    start: Int,
    end: Int,
    secret: Boolean,
    showSecret: Boolean,
    colors: TextColors
): AnnotatedString = buildAnnotatedString {
    val s = start.coerceIn(0, text.length)
    val e = end.coerceIn(s, text.length)
    append(text.substring(0, s))
    withStyle(SpanStyle(background = colors.highlight, fontWeight = FontWeight.SemiBold)) {
        append(if (secret && !showSecret) HIDDEN_MARK else text.substring(s, e))
    }
    append(text.substring(e))
}

/** The same masked text, with the finding replaced by the kind of tag it would become. */
fun suggestedText(text: String, start: Int, end: Int, tag: String, colors: TextColors): AnnotatedString =
    buildAnnotatedString {
        val s = start.coerceIn(0, text.length)
        val e = end.coerceIn(s, text.length)
        append(text.substring(0, s))
        withStyle(
            SpanStyle(color = colors.aliasText, background = colors.aliasBackground, fontWeight = FontWeight.SemiBold)
        ) {
            append(tag)
        }
        append(text.substring(e))
    }
