package io.github.swastikamondal24.chatsmadeeasier.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.LocalAppColors
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.Spacing
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.Wordmark

/*
 * Brand pieces for Home (step 14b): the logo, the app name in the display
 * font, and the small feature tiles.
 *
 * The logo is drawn in code with Canvas, not shipped as a PNG, so it is sharp
 * at any size and needs no image file (Python analogy: drawing it with
 * matplotlib patches instead of loading a picture). Alternative considered: a
 * vector drawable XML; Canvas keeps the shapes next to the colours they use
 * from the theme.
 */

/**
 * Two chat bubbles on a mint-to-blue tile, with a small spark: "chats, made
 * easier". Decorative, so TalkBack skips it (the app name is read instead).
 */
@Composable
fun AppLogo(modifier: Modifier = Modifier, size: Dp = 56.dp) {
    val colors = LocalAppColors.current
    val mint = MaterialTheme.colorScheme.primary
    val ink = MaterialTheme.colorScheme.background
    Canvas(modifier.size(size).clearAndSetSemantics { }) {
        val s = this.size.minDimension
        // The tile: a rounded square with a diagonal gradient.
        drawRoundRect(
            brush = Brush.linearGradient(listOf(mint, colors.info), Offset.Zero, Offset(s, s)),
            cornerRadius = CornerRadius(s * 0.28f)
        )
        // Back bubble (smaller, top right), drawn in the dark ink at low alpha.
        drawBubble(Offset(s * 0.40f, s * 0.20f), Size(s * 0.42f, s * 0.30f), ink.copy(alpha = 0.35f), tailLeft = false)
        // Front bubble (bigger, bottom left), solid ink.
        drawBubble(Offset(s * 0.16f, s * 0.40f), Size(s * 0.50f, s * 0.34f), ink, tailLeft = true)
        // Three dots inside the front bubble: "a conversation".
        val dotY = s * 0.57f
        for (i in 0..2) {
            drawCircle(mint, radius = s * 0.035f, center = Offset(s * (0.29f + i * 0.12f), dotY))
        }
        // A four-point spark, top left: the "easier" part.
        drawPath(spark(Offset(s * 0.24f, s * 0.24f), s * 0.11f), Color.White.copy(alpha = 0.92f))
    }
}

private fun DrawScope.drawBubble(topLeft: Offset, size: Size, color: Color, tailLeft: Boolean) {
    drawRoundRect(color, topLeft, size, CornerRadius(size.height * 0.45f))
    // The tail: a small triangle under one bottom corner.
    val tailX = if (tailLeft) topLeft.x + size.width * 0.18f else topLeft.x + size.width * 0.82f
    val bottom = topLeft.y + size.height
    val tail = Path().apply {
        moveTo(tailX - size.width * 0.10f, bottom - size.height * 0.20f)
        lineTo(tailX + size.width * 0.10f, bottom - size.height * 0.20f)
        lineTo(if (tailLeft) tailX - size.width * 0.12f else tailX + size.width * 0.12f, bottom + size.height * 0.28f)
        close()
    }
    drawPath(tail, color)
}

/** A four-point star centred on [c]: long points of length [r], pinched waist. */
private fun spark(c: Offset, r: Float): Path = Path().apply {
    val w = r * 0.28f
    moveTo(c.x, c.y - r)
    quadraticTo(c.x + w * 0.4f, c.y - w * 0.4f, c.x + r, c.y)
    quadraticTo(c.x + w * 0.4f, c.y + w * 0.4f, c.x, c.y + r)
    quadraticTo(c.x - w * 0.4f, c.y + w * 0.4f, c.x - r, c.y)
    quadraticTo(c.x - w * 0.4f, c.y - w * 0.4f, c.x, c.y - r)
    close()
}

/**
 * The app name in the display serif, with the last word in mint:
 * "Chats Made *Easier*". [name] is the full app name; [accentWord] is the part
 * to colour (kept as a string resource so a translation can choose it).
 */
@Composable
fun AppWordmark(name: String, accentWord: String, modifier: Modifier = Modifier) {
    val mint = MaterialTheme.colorScheme.primary
    val text = buildAnnotatedString {
        val at = name.lastIndexOf(accentWord)
        if (at < 0 || accentWord.isEmpty()) {
            append(name)
        } else {
            append(name.substring(0, at))
            withStyle(SpanStyle(color = mint)) { append(accentWord) }
            append(name.substring(at + accentWord.length))
        }
    }
    Text(
        text,
        style = Wordmark,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = modifier.semantics { contentDescription = name }
    )
}

/**
 * One feature tile: an emoji in a tinted circle, a short title and a line
 * under it. [tint] colours the circle so the four tiles are easy to tell apart.
 */
@Composable
fun FeatureTile(icon: String, title: String, body: String, tint: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface
    ) {
        Column(Modifier.padding(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Box(
                Modifier
                    .size(36.dp)
                    .background(tint.copy(alpha = 0.18f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(icon, style = MaterialTheme.typography.titleMedium, modifier = Modifier.clearAndSetSemantics { })
            }
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(body, style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.muted)
        }
    }
}

/** Two tiles side by side, same height feel; used to build the 2 x 2 grid. */
@Composable
fun TileRow(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
        content = content
    )
}
