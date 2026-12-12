package io.github.swastikamondal24.chatsmadeeasier

import android.os.Looper
import android.util.Log
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportSource
import io.github.swastikamondal24.chatsmadeeasier.importing.ImportViewModel
import io.github.swastikamondal24.chatsmadeeasier.ui.AppRoot
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.ChatsMadeEasierTheme
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.concurrent.TimeUnit
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.Timeout
import org.junit.runner.RunWith

/**
 * Step 9a on a real device or emulator: the whole import, review and view
 * flow through the actual screens, (MainActivityTest covers the activity).
 * The chat is synthetic and built at run time.
 *
 * The import runs on a background dispatcher that Compose's test clock does
 * not track, so the test waits for each screen with waitUntil.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ImportFlowTest {
    val compose = createComposeRule()

    // A hung test fails after 2 minutes with the stuck thread's stack, instead of
    // stalling the whole CI job. Outermost, so it also covers the Compose rule.
    @get:Rule val rules: RuleChain = RuleChain
        .outerRule(Timeout.builder().withTimeout(120, TimeUnit.SECONDS).withLookingForStuckThread(true).build())
        .around(compose)

    private val timeout = 20_000L

    private class Bytes(private val bytes: ByteArray) : ImportSource {
        override val reopenable = true

        override fun open(): InputStream = ByteArrayInputStream(bytes)
    }

    private fun chat(vararg texts: String) = Bytes(
        texts.mapIndexed { i, t ->
            "%02d/04/2026, 10:%02d - %s: %s\n".format(13, i, if (i % 2 == 0) "Asha Rao" else "Ravi Kumar", t)
        }.joinToString("").toByteArray()
    )

    /**
     * Diagnostics: if the test is still running after 60 s, log the main thread's
     * stack every 5 s (tag MainWatch), so a UI that never goes idle shows what it is doing.
     */
    private fun startWatchdog(): Thread = Thread {
        try {
            Thread.sleep(60_000)
            val main = Looper.getMainLooper().thread
            repeat(8) {
                Log.w("MainWatch", main.stackTrace.take(40).joinToString("\n  at ", prefix = "main: "))
                Thread.sleep(5_000)
            }
        } catch (_: InterruptedException) {
            // test finished
        }
    }.apply {
        isDaemon = true
        start()
    }

    @Test fun importReviewMaskFinishAndView() {
        val watchdog = startWatchdog()
        try {
            flow()
        } finally {
            watchdog.interrupt()
        }
    }

    private fun flow() {
        val vm = ImportViewModel()
        compose.setContent { ChatsMadeEasierTheme { AppRoot(vm) } }
        compose.onNodeWithTag("open_export").assertExists()

        compose.runOnUiThread {
            vm.offer(
                chat("call me on nine eight seven six five four three two one zero", "see you at the station", "ok")
            )
        }
        compose.waitUntilExactlyOneExists(hasTestTag("start_review"), timeout)
        compose.onNodeWithTag("start_review").performClick()

        compose.waitUntilExactlyOneExists(hasTestTag("mask_value"), timeout)
        compose.onNodeWithTag("mask_value").performScrollTo().performClick()

        compose.waitUntilExactlyOneExists(hasTestTag("finish_review"), timeout)
        compose.onNodeWithTag("finish_review").performClick()

        compose.waitUntilExactlyOneExists(hasTestTag("status_checked"), timeout)
        // Original view first: the person's words, on screen only.
        // Small screens (API 29 emulator) show only the header at first: scroll the list.
        compose.onNodeWithTag("messages").performScrollToNode(hasText("Asha Rao", substring = true))
        compose.onNodeWithTag("mode_masked").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("messages").performScrollToNode(hasText("PHONE_1", substring = true))
    }
}
