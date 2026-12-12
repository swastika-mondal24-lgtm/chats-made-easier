package io.github.swastikamondal24.chatsmadeeasier.ui.screens

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import io.github.swastikamondal24.chatsmadeeasier.ui.TextColors
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.LocalAppColors

/** Message-text colours from the current theme. */
@Composable
fun rememberTextColors(): TextColors {
    val app = LocalAppColors.current
    return TextColors(
        aliasText = MaterialTheme.colorScheme.primary,
        aliasBackground = app.aliasChip,
        revealed = MaterialTheme.colorScheme.onSurface,
        hidden = app.muted,
        highlight = app.findingHighlight
    )
}
