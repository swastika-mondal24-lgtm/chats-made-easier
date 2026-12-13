package io.github.swastikamondal24.chatsmadeeasier.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.swastikamondal24.chatsmadeeasier.R

/*
 * The app's design system (step 9). Dark first: deep charcoal and navy
 * surfaces, one restrained mint accent, amber for "needs review" and soft red
 * for "blocked". Every colour, size and shape lives here, so screens never
 * hard-code a style.
 *
 * Dynamic (wallpaper) colour is off on purpose: severity colours must mean the
 * same thing on every phone. Contrast of text on these surfaces is above 4.5:1
 * (body #EEF4FA on #101722 is about 16:1; muted #B5C3D3 on #1A2635 about 9:1).
 * Severity is never shown by colour alone: every pill also has a word.
 */

/** Raw palette. Screens use [AppColors] or MaterialTheme, never these directly. */
private object Palette {
    val Background = Color(0xFF101722)
    val Surface = Color(0xFF1A2635)
    val Elevated = Color(0xFF223144)
    val Mint = Color(0xFF70DFC7)
    val OnMint = Color(0xFF00382E)
    val Amber = Color(0xFFFFCB78)
    val Red = Color(0xFFFFA2A8)
    val Info = Color(0xFFA9BFFF)
    val Text = Color(0xFFEEF4FA)
    val Muted = Color(0xFFB5C3D3)
    val Outline = Color(0xFF576B81)
}

/** Meaning-based colours that Material's scheme has no slot for. */
@Immutable
data class AppColors(
    val review: Color,
    val blocked: Color,
    val info: Color,
    val checked: Color,
    val elevated: Color,
    val muted: Color,
    /** Background behind an alias chip or a highlighted finding. */
    val aliasChip: Color,
    val findingHighlight: Color
)

val LocalAppColors = staticCompositionLocalOf {
    AppColors(
        review = Palette.Amber,
        blocked = Palette.Red,
        info = Palette.Info,
        checked = Palette.Mint,
        elevated = Palette.Elevated,
        muted = Palette.Muted,
        aliasChip = Palette.Mint.copy(alpha = 0.16f),
        findingHighlight = Palette.Amber.copy(alpha = 0.28f)
    )
}

/** Spacing on a 4/8 dp grid. */
object Spacing {
    val xs = 4.dp
    val s = 8.dp
    val m = 12.dp
    val l = 16.dp
    val xl = 20.dp
    val xxl = 24.dp
    val screen = 20.dp
    val section = 24.dp

    /** Main buttons: at least 52 dp tall (touch targets are 48 dp minimum). */
    val primaryButtonHeight = 54.dp
}

private val colorScheme = darkColorScheme(
    primary = Palette.Mint,
    onPrimary = Palette.OnMint,
    primaryContainer = Palette.Elevated,
    onPrimaryContainer = Palette.Text,
    secondary = Palette.Info,
    onSecondary = Palette.Background,
    background = Palette.Background,
    onBackground = Palette.Text,
    surface = Palette.Surface,
    onSurface = Palette.Text,
    surfaceVariant = Palette.Elevated,
    onSurfaceVariant = Palette.Muted,
    surfaceContainer = Palette.Surface,
    surfaceContainerHigh = Palette.Elevated,
    surfaceContainerHighest = Palette.Elevated,
    surfaceContainerLow = Palette.Surface,
    surfaceContainerLowest = Palette.Background,
    outline = Palette.Outline,
    outlineVariant = Palette.Outline.copy(alpha = 0.5f),
    error = Palette.Red,
    onError = Palette.Background
)

/**
 * Display serif for the app name on Home only (step 14b): DM Serif Display,
 * SIL Open Font License, bundled in res/font (licence text in
 * docs/licenses). Bundled rather than a "downloadable font" so the app still
 * fetches nothing from Google Fonts at run time.
 */
private val DisplaySerif = FontFamily(Font(R.font.dm_serif_display))

/** The Home wordmark style. */
val Wordmark = TextStyle(fontFamily = DisplaySerif, fontSize = 42.sp, lineHeight = 46.sp)

/** Everything else uses the system font (Roboto), so no other font files. */
private val typography = Typography(
    displaySmall = TextStyle(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold),
    headlineMedium = TextStyle(fontSize = 27.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold),
    titleLarge = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold),
    titleMedium = TextStyle(fontSize = 17.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 15.sp, lineHeight = 22.sp),
    bodySmall = TextStyle(fontSize = 13.sp, lineHeight = 18.sp),
    labelLarge = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    labelMedium = TextStyle(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.8.sp)
)

private val shapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

/** The app theme. Always dark in this release (a light theme can be added later from the same tokens). */
@Composable
fun ChatsMadeEasierTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalAppColors provides LocalAppColors.current) {
        MaterialTheme(colorScheme = colorScheme, typography = typography, shapes = shapes, content = content)
    }
}
