package io.github.swastikamondal24.chatsmadeeasier

import android.os.Looper
import android.util.Log
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
        // Masked view: what analysis may read. The first message is near the top of
        // the list in this view, even on the small API 29 screen.
        // (Scrolling the list with performScrollToNode left Compose's test idling
        // resource busy forever while the app's main thread sat idle, on both
        // emulators; the app itself was not busy. So the test does not scroll.)
        compose.onNodeWithTag("mode_masked").performClick()
        waitWithTree(hasText("PHONE_1", substring = true))
        // Display-only reveal: tags turn back into the person's names on screen.
        compose.onNodeWithTag("reveal_all").performClick()
        waitWithTree(hasText("Asha Rao", substring = true))
    }

    /**
     * Waits like waitUntilAtLeastOneExists, but on a timeout the failure carries
     * what the screen showed (the semantics tree), so a CI log says why.
     */
    private fun waitWithTree(matcher: SemanticsMatcher) {
        try {
            compose.waitUntilAtLeastOneExists(matcher, timeout)
        } catch (e: ComposeTimeoutException) {
            val tree = compose.onAllNodes(isRoot()).fetchSemanticsNodes().joinToString("\n") { root ->
                printTree(root)
            }
            Log.e("ImportFlowTree", tree)
            throw AssertionError("${e.message}\nScreen:\n${tree.take(2500)}", e)
        }
    }

    private fun printTree(node: SemanticsNode, depth: Int = 0): String = buildString {
        val c = node.config
        val parts = listOfNotNull(
            c.getOrNull(SemanticsProperties.TestTag)?.let { "tag=$it" },
            c.getOrNull(SemanticsProperties.Text)?.joinToString("|")?.let { "text=${it.take(80)}" },
            c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString("|")?.let { "desc=$it" }
        )
        if (parts.isNotEmpty()) append("  ".repeat(depth)).append(parts.joinToString(" ")).append('\n')
        node.children.forEach { append(printTree(it, depth + 1)) }
    }
}
