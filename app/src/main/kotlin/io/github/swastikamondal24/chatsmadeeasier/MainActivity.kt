package io.github.swastikamondal24.chatsmadeeasier

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.content.IntentCompat
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import io.github.swastikamondal24.chatsmadeeasier.cloud.AppCloudAccess
import io.github.swastikamondal24.chatsmadeeasier.core.storage.SavedChatStorage
import io.github.swastikamondal24.chatsmadeeasier.importing.ImportViewModel
import io.github.swastikamondal24.chatsmadeeasier.importing.ShareCheck
import io.github.swastikamondal24.chatsmadeeasier.importing.ShareIntake
import io.github.swastikamondal24.chatsmadeeasier.importing.ShareRequest
import io.github.swastikamondal24.chatsmadeeasier.importing.StoreShelf
import io.github.swastikamondal24.chatsmadeeasier.importing.UriImportSource
import io.github.swastikamondal24.chatsmadeeasier.model.AppModelManager
import io.github.swastikamondal24.chatsmadeeasier.ui.AppRoot
import io.github.swastikamondal24.chatsmadeeasier.ui.ScreenCapture
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.ChatsMadeEasierTheme

/**
 * The app's single Activity (a window Android can start: from the launcher,
 * or from WhatsApp's share sheet with a chat export attached).
 *
 * Its jobs, all thin:
 * - Screen capture: FLAG_SECURE is set before the first frame, then the saved
 *   choice from "Allow screenshots and screen recording" ([ScreenCapture]) is
 *   applied. Capture is allowed by default; turning the switch off blocks
 *   screenshots, recording and the Recents thumbnail.
 * - Turn incoming share intents into a [ShareRequest] and pass the checked
 *   result to the view model. launchMode="singleTop" in the manifest makes a
 *   second share arrive in [onNewIntent] instead of stacking a new window.
 * - Report background/foreground to the view model for the session timeout.
 *
 * `by viewModels { ... }` is a Kotlin delegated property: the first access asks
 * Android's ViewModelProvider for the view model, which keeps the same object
 * across rotations (Python analogy: a cached property backed by a registry).
 */
class MainActivity : ComponentActivity() {
    private val vm: ImportViewModel by viewModels {
        // The view model gets the process-wide encrypted storage (step 9b). Storage is
        // not created until the person saves a chat; opening it only reads what exists.
        viewModelFactory {
            initializer {
                ImportViewModel(
                    shelf = StoreShelf(SavedChatStorage.forApp(applicationContext)),
                    models = AppModelManager(applicationContext),
                    cloud = AppCloudAccess(applicationContext)
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Before any content is drawn, so no frame is ever capturable, unless the person
        // turned on "Allow screenshots and screen recording" (step 13e).
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        ScreenCapture.apply(window, ScreenCapture.allowed(this))
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            // First start: the intent may carry a share.
            handle(intent)
        } else if (vm.isFresh) {
            // Android killed the process while the app was in the background and is now
            // restoring it. The chat lived only in memory, so it is gone: say so.
            // (A rotation keeps the view model, so isFresh is false then.)
            vm.noteRestart()
        }
        setContent {
            ChatsMadeEasierTheme {
                AppRoot(vm)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        vm.onForeground()
    }

    override fun onStop() {
        super.onStop()
        // Not when rotating: the activity is rebuilt right away, the app never left the screen.
        if (!isChangingConfigurations) vm.onBackground()
    }

    private fun handle(intent: Intent?) {
        if (intent == null || intent.getBooleanExtra(EXTRA_HANDLED, false)) return
        // Reopened from Recents: the share it carries is old and its read grant has likely expired.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val clip = intent.clipData
        val clipUris = if (clip == null) emptyList() else (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
        val stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        // The checker works on strings (JVM-testable); keep the Uri objects to hand back the accepted one.
        val byText = (listOfNotNull(stream) + clipUris).associateBy { it.toString() }
        val request = ShareRequest(
            action = intent.action,
            mimeType = intent.type,
            stream = stream?.toString(),
            clipUris = clipUris.map { it.toString() }
        )
        when (val check = ShareIntake.check(request)) {
            is ShareCheck.Accepted -> byText[check.uri]?.let { vm.offer(UriImportSource(contentResolver, it)) }
            is ShareCheck.Refused -> vm.refuseShare(check.reason)
            ShareCheck.NotAShare -> Unit
        }
        // Mark the share as used so it is never imported twice. The intent itself is kept:
        // replacing it would change its identity (action, type), which Android and test
        // tools use to match the activity to the intent that started it.
        intent.putExtra(EXTRA_HANDLED, true)
    }

    private companion object {
        const val EXTRA_HANDLED = "io.github.swastikamondal24.chatsmadeeasier.HANDLED"
    }
}
