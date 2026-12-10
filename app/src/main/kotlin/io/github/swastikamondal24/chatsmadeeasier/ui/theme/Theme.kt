package io.github.swastikamondal24.chatsmadeeasier.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/**
 * App-wide Material 3 theme.
 *
 * On Android 12+ it uses "dynamic colour", taken from the user's wallpaper.
 * On older versions it falls back to Material's default light or dark palette.
 * A branded palette can replace the fallback later without touching any screen.
 */
@Composable
fun ChatsMadeEasierTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colorScheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> darkColorScheme()

        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = colorScheme, content = content)
}
