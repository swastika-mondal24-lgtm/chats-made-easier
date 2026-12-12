package io.github.swastikamondal24.chatsmadeeasier.importing

import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportSource
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ReviewAction
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The view model's flow on the JVM: import, review, finish, back, replace and
 * timeout. Every chat is synthetic and built at run time.
 *
 * Coroutines are driven by a test dispatcher (Python analogy: a fake event
 * loop the test steps by hand), used both as Main and as the work dispatcher,
 * so advanceUntilIdle() runs everything to completion deterministically.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ImportViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private var now = 0L

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm() = ImportViewModel(work = dispatcher, clock = { now })

    private class Bytes(private val bytes: ByteArray) : ImportSource {
        override val reopenable = true

        override fun open(): InputStream = ByteArrayInputStream(bytes)
    }

    /** Android-style export lines, formatted here so the file holds no export headers. */
    private fun chat(vararg texts: String): ImportSource = Bytes(
        texts.mapIndexed { i, t ->
            "%02d/04/2026, 10:%02d - %s: %s\n".format(
                13 + i / 60,
                i % 60,
                if (i % 2 ==
                    0
                ) {
                    "Asha Rao"
                } else {
                    "Ravi Kumar"
                },
                t
            )
        }.joinToString("").toByteArray()
    )

    private val spelledPhone = "call me on nine eight seven six five four three two one zero"
    private val clean = arrayOf("see you at the station", "running late", "ok, by the clock tower", "done")

    private fun TestScope.imported(vm: ImportViewModel, source: ImportSource) {
        vm.offer(source)
        advanceUntilIdle()
    }

    @Test fun `a clean chat opens the report and is verified`() = runTest(dispatcher) {
        val vm = vm()
        assertTrue(vm.isFresh)
        imported(vm, chat(*clean))
        val s = vm.state.value
        assertEquals(Screen.Report, s.screen)
        val session = requireNotNull(s.session)
        assertTrue(session.verified)
        assertNull(session.review)
        assertEquals(clean.size, session.messages.size)
        assertTrue("originals are kept for the display", session.display.originalsAvailable)
        assertFalse(vm.isFresh)
    }

    @Test fun `review then finish verifies and opens the conversation`() = runTest(dispatcher) {
        val vm = vm()
        imported(vm, chat(spelledPhone, *clean))
        vm.open(Screen.Review)
        val review = vm.state.value.session!!.review!!
        assertEquals(1, review.remaining)
        val item = review.items.single()
        assertTrue(item.blocked)
        vm.act(ReviewAction.Mask(item.sequence, item.findings.single().id))
        advanceUntilIdle()
        assertEquals(0, vm.state.value.session!!.review!!.remaining)
        assertFalse(vm.state.value.busy)

        vm.finishReview()
        advanceUntilIdle()
        val s = vm.state.value
        assertEquals(Screen.Conversation, s.screen)
        assertTrue(s.session!!.verified)
        assertEquals(Notice.CHECKS_COMPLETED, s.notice)
        assertEquals("call me on PHONE_1", s.session.messages.first { it.sequence == item.sequence }.maskedText)
        // Back from the conversation returns to the report, not to the finished review.
        assertTrue(vm.back())
        assertEquals(Screen.Report, vm.state.value.screen)
    }

    @Test fun `a blocked item cannot be marked not private`() = runTest(dispatcher) {
        val vm = vm()
        imported(vm, chat(spelledPhone, *clean))
        val item = vm.state.value.session!!.review!!.items.single()
        vm.act(ReviewAction.NotSensitive(item.sequence, item.findings.single().id))
        advanceUntilIdle()
        assertEquals(Notice.NOT_ALLOWED, vm.state.value.notice)
        assertEquals(1, vm.state.value.session!!.review!!.remaining)
    }

    @Test fun `finishing with open items reports how many remain`() = runTest(dispatcher) {
        val vm = vm()
        imported(vm, chat(spelledPhone, *clean))
        vm.finishReview()
        advanceUntilIdle()
        assertEquals(Notice.STILL_NEEDS_REVIEW, vm.state.value.notice)
        assertEquals(1, vm.state.value.noticeCount)
        assertFalse(vm.state.value.session!!.verified)
    }

    @Test fun `a second share asks before replacing the open chat`() = runTest(dispatcher) {
        val vm = vm()
        imported(vm, chat(*clean))
        val first = vm.state.value.session
        vm.offer(chat(spelledPhone, *clean))
        assertTrue(vm.state.value.confirmReplace)
        vm.confirmReplace(false)
        advanceUntilIdle()
        assertTrue(vm.state.value.session === first)

        vm.offer(chat(spelledPhone, *clean))
        vm.confirmReplace(true)
        advanceUntilIdle()
        assertNotNull(vm.state.value.session!!.review)
    }

    @Test fun `a refused share never interrupts an open chat`() = runTest(dispatcher) {
        val vm = vm()
        imported(vm, chat(*clean))
        vm.refuseShare(ShareRefusal.MULTIPLE_FILES)
        assertEquals(Screen.Report, vm.state.value.screen)
    }

    @Test fun `the chat is discarded after the background timeout`() = runTest(dispatcher) {
        val vm = vm()
        imported(vm, chat(*clean))
        vm.onBackground()
        now += 60_000
        vm.onForeground()
        assertNotNull("one minute away keeps the chat", vm.state.value.session)

        vm.onBackground()
        now += 5 * 60_000
        vm.onForeground()
        assertNull(vm.state.value.session)
        assertEquals(Screen.Problem(ProblemKind.Expired), vm.state.value.screen)
    }

    @Test fun `back from the report would close the chat, so the screen asks first`() = runTest(dispatcher) {
        val vm = vm()
        imported(vm, chat(*clean))
        assertTrue(vm.backWouldCloseChat())
        vm.open(Screen.Conversation)
        assertFalse(vm.backWouldCloseChat())
        vm.closeChat()
        assertNull(vm.state.value.session)
        assertEquals(Screen.Home, vm.state.value.screen)
        assertFalse("nothing to go back to", vm.back())
    }

    @Test fun `a file that is not a chat shows the problem screen and keeps nothing`() = runTest(dispatcher) {
        val vm = vm()
        imported(vm, Bytes("%PDF-1.7 not a chat at all".toByteArray()))
        val screen = vm.state.value.screen
        assertTrue("$screen", screen is Screen.Problem && screen.problem is ProblemKind.Unsupported)
        assertNull(vm.state.value.session)
    }

    @Test fun `display choices never touch the review`() = runTest(dispatcher) {
        val vm = vm()
        imported(vm, chat(spelledPhone, *clean))
        val revision = vm.state.value.session!!.review!!.revision
        vm.setMode(ViewMode.MASKED)
        vm.setRevealAll(true)
        vm.uncover(0)
        assertEquals(revision, vm.state.value.session!!.review!!.revision)
        assertEquals(ViewMode.MASKED, vm.state.value.view.mode)
        vm.setRevealAll(false)
        assertTrue(vm.state.value.view.revealed.isEmpty())
    }
}
