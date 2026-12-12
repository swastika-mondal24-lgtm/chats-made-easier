package io.github.swastikamondal24.chatsmadeeasier

import android.content.Intent
import android.view.WindowManager
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.rules.Timeout
import org.junit.runner.RunWith

/** The activity's own duties: secure window, launcher start, and checking incoming shares. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class MainActivityTest {
    // An empty rule: the activity under test is started by ActivityScenario with our own intent.
    val compose = createEmptyComposeRule()

    // A hung test fails after 2 minutes with the stuck thread's stack, instead of
    // stalling the whole CI job. Outermost, so it also covers the Compose rule.
    @get:Rule val rules: RuleChain = RuleChain
        .outerRule(Timeout.builder().withTimeout(120, TimeUnit.SECONDS).withLookingForStuckThread(true).build())
        .around(compose)

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun windowIsSecureAndHomeShows() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val flags = activity.window.attributes.flags
                assertTrue("FLAG_SECURE must be set", flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
            }
            compose.waitUntilExactlyOneExists(hasTestTag("open_export"), 10_000)
        }
    }

    @Test fun aShareWithoutAFileIsRefusedPolitely() {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, "just some text")
        ActivityScenario.launch<MainActivity>(intent).use {
            compose.waitUntilExactlyOneExists(hasText(context.getString(R.string.problem_share_no_file)), 10_000)
        }
    }
}
