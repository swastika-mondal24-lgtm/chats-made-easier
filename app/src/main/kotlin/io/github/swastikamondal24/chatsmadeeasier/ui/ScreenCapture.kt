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
 * FLAG_SECURE blocks screenshots, screen recording, screen sharing and the
 * Recents thumbnail. Swastika asked for capture to be ALLOWED by default (she
 * records the app for demos), so [DEFAULT] is true and the window is secured
 * only when the person turns the switch off. MainActivity still sets
 * FLAG_SECURE before the first frame and then applies the saved choice, so a
 * failure to read the choice falls back to the secure state. The choice is
 * one boolean in the app's private preferences (no chat data), excluded from
 * backups like everything else in this app.
 *
 * (Python analogy: a module-level helper around a tiny key-value store.)
 */
object ScreenCapture {
    private const val PREFS = "screen"
    private const val KEY = "allow_capture"

    /** Capture is allowed until the person turns it off (ADR 0023, T38). */
    const val DEFAULT = true

    fun allowed(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, DEFAULT)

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
