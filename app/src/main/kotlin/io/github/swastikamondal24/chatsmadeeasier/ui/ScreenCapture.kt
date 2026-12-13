package io.github.swastikamondal24.chatsmadeeasier.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.Window
import android.view.WindowManager
import androidx.core.content.edit

/**
 * The "Allow screenshots and screen recording" setting (step 13e).
 *
 * By default every window has FLAG_SECURE: no screenshots, no screen
 * recording, no screen sharing, and a blank Recents thumbnail, because every
 * screen may show chat text. The person can lift it, for example to record a
 * demo, and put it back at any time. Off by default; the choice is one
 * boolean in the app's private preferences (no chat data), excluded from
 * backups like everything else in this app.
 *
 * (Python analogy: a module-level helper around a tiny key-value store.)
 */
object ScreenCapture {
    private const val PREFS = "screen"
    private const val KEY = "allow_capture"

    fun allowed(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    /** Saves the choice and applies it to [activity]'s window at once. */
    fun set(activity: Activity, allow: Boolean) {
        activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(KEY, allow) }
        apply(activity.window, allow)
    }

    fun apply(window: Window, allow: Boolean) {
        if (allow) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }
}

/** The Activity behind a Compose context (contexts can be wrapped, for example by a theme). */
tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
