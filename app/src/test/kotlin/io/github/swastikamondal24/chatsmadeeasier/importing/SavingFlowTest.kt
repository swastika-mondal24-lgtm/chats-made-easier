package io.github.swastikamondal24.chatsmadeeasier.importing

import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportOptions
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportSource
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ReviewAction
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.VerifiedConversation
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.core.model.ChatId
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Step 9b's save flow in the view model, against a fake shelf (no database):
 * destination first, preview, save, list, open, delete. The real storage is
 * covered by the device tests in :core:storage. Chats are synthetic.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SavingFlowTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    /** Records what the view model asked for and answers with scripted results. */
    private class FakeShelf : ChatShelf {
        override val available = true
        var created = false
        var problem: ShelfProblem? = null
        val list = MutableStateFlow<List<SavedChatSummary>>(emptyList())
        var plan: SavePlan = SavePlan.New(0)
        var lastSaved: VerifiedConversation? = null
        var lastNames: Map<Alias, String> = emptyMap()
        var lastReplace = false
        val prepared = ArrayList<Destination>()
        val stored = HashMap<ChatId, List<SavedMessage>>()

        private class P(override val destination: Destination) : PreparedSave {
            override fun optionsFor(base: ImportOptions) = base
        }

        override suspend fun open(create: Boolean): ShelfOpen {
            problem?.let { return ShelfOpen.Problem(it) }
            if (create) created = true
            return if (created) ShelfOpen.Ready else ShelfOpen.NotCreated
        }

        override suspend fun chats(): Flow<List<SavedChatSummary>> = list

        override suspend fun prepare(destination: Destination): PrepareResult {
            problem?.let { return PrepareResult.Unavailable(it) }
            if (destination is Destination.Existing && list.value.none { it.chatId == destination.chatId }) {
                return PrepareResult.Failed(SaveFailure.NOT_FOUND)
            }
            created = true
            prepared += destination
            return PrepareResult.Ready(P(destination))
        }

        override suspend fun preview(prepared: PreparedSave, conversation: VerifiedConversation) = PlanResult.Ok(plan)

        override suspend fun save(
            prepared: PreparedSave,
            conversation: VerifiedConversation,
            replace: Boolean,
            memberNames: Map<Alias, String>
        ): SaveOutcome {
            if (plan is SavePlan.NeedsChoice && !replace) return SaveOutcome.NotSaved(plan)
            if (plan is SavePlan.AlreadySaved || plan is SavePlan.NothingNew) return SaveOutcome.NotSaved(plan)
            lastSaved = conversation
            lastNames = memberNames
            lastReplace = replace
            val id = (prepared.destination as? Destination.Existing)?.chatId ?: ChatId.random()
            stored[id] = conversation.messages.map {
                SavedMessage(it.sequence, it.dateTime, it.senderAlias, it.kind, it.maskedText)
            }
            list.value =
                listOf(
                    SavedChatSummary(id, "Asha Rao, Ravi Kumar", Instant.EPOCH, conversation.messages.size, 2, false)
                ) +
                list.value.filter { it.chatId != id }
            return SaveOutcome.Saved(id, conversation.messages.size, 0, replace)
        }

        override suspend fun page(chatId: ChatId, fromSequence: Long, limit: Int): List<SavedMessage>? =
            stored[chatId]?.filter { it.sequence >= fromSequence }?.take(limit)

        override suspend fun memberNames(chatId: ChatId) = lastNames

        override suspend fun delete(chatId: ChatId): Boolean {
            list.value = list.value.filter { it.chatId != chatId }
            return stored.remove(chatId) != null
        }

        override suspend fun deleteAll(): Boolean {
            list.value = emptyList()
            stored.clear()
            created = false
            return true
        }
    }

    private class Bytes(private val bytes: ByteArray) : ImportSource {
        override val reopenable = true

        override fun open(): InputStream = ByteArrayInputStream(bytes)
    }

    private fun chat(vararg texts: String): ImportSource = Bytes(
        texts.mapIndexed { i, t ->
            "%02d/04/2026, 10:%02d - %s: %s\n".format(13, i, if (i % 2 == 0) "Asha Rao" else "Ravi Kumar", t)
        }.joinToString("").toByteArray()
    )

    private val clean = arrayOf("see you at the station", "running late", "ok, by the clock tower", "done")
    private val spelledPhone = "call me on nine eight seven six five four three two one zero"

    private fun vm(shelf: ChatShelf) = ImportViewModel(work = dispatcher, shelf = shelf)

    private fun TestScope.offer(vm: ImportViewModel, source: ImportSource, preset: Destination? = null) {
        vm.offer(source, preset)
        advanceUntilIdle()
    }

    @Test fun `the destination is asked before anything is read`() = runTest(dispatcher) {
        val shelf = FakeShelf()
        val vm = vm(shelf)
        advanceUntilIdle()
        assertEquals(ShelfView.Empty, vm.state.value.shelf)
        offer(vm, chat(*clean))
        assertEquals(Screen.ChooseDestination, vm.state.value.screen)
        assertNull(vm.state.value.session)
        assertTrue("nothing prepared yet", shelf.prepared.isEmpty())
    }

    @Test fun `save a new chat with member names, then it opens from the list`() = runTest(dispatcher) {
        val shelf = FakeShelf()
        val vm = vm(shelf)
        offer(vm, chat(*clean))
        vm.chooseDestination(Destination.NewChat)
        advanceUntilIdle()
        assertEquals(Screen.Report, vm.state.value.screen)
        shelf.plan = SavePlan.New(clean.size)

        vm.openSave()
        advanceUntilIdle()
        assertEquals(Screen.SaveChat, vm.state.value.screen)
        assertEquals(SavePlan.New(clean.size), vm.state.value.save!!.plan)
        assertEquals(2, vm.state.value.save!!.names)

        vm.save()
        advanceUntilIdle()
        val s = vm.state.value
        assertEquals(Screen.SavedChat, s.screen)
        assertNull("the temporary session is dropped after saving", s.session)
        assertEquals(Notice.SAVED, s.notice)
        assertEquals(mapOf(Alias("PERSON_1") to "Asha Rao", Alias("PERSON_2") to "Ravi Kumar"), shelf.lastNames)
        assertEquals(clean.size, s.saved!!.messages.size)
        assertTrue(s.saved.endReached)
        assertTrue(s.shelf is ShelfView.Ready)
        // Back from the saved chat goes home and clears it from memory.
        assertTrue(vm.back())
        assertEquals(Screen.Home, vm.state.value.screen)
        assertNull(vm.state.value.saved)
    }

    @Test fun `a chat needing review cannot be saved before the final check`() = runTest(dispatcher) {
        val shelf = FakeShelf()
        val vm = vm(shelf)
        offer(vm, chat(spelledPhone, *clean))
        vm.chooseDestination(Destination.NewChat)
        advanceUntilIdle()
        vm.openSave()
        assertEquals("no save step without a verified conversation", Screen.Report, vm.state.value.screen)

        val item = vm.state.value.session!!.review!!.items.single()
        vm.act(ReviewAction.Exclude(item.sequence))
        vm.finishReview()
        advanceUntilIdle()
        vm.openSave()
        advanceUntilIdle()
        assertEquals(1, vm.state.value.save!!.leftOut)
        vm.save()
        advanceUntilIdle()
        assertEquals("the left-out message is not saved", clean.size, shelf.lastSaved!!.messages.size)
    }

    @Test fun `just look never touches storage`() = runTest(dispatcher) {
        val shelf = FakeShelf()
        val vm = vm(shelf)
        offer(vm, chat(*clean))
        vm.chooseDestination(Destination.JustLook)
        advanceUntilIdle()
        assertEquals(Screen.Report, vm.state.value.screen)
        vm.openSave()
        assertEquals(Screen.Report, vm.state.value.screen)
        assertFalse(shelf.created)
    }

    @Test fun `already saved and nothing new offer the saved chat instead`() = runTest(dispatcher) {
        val shelf = FakeShelf()
        val vm = vm(shelf)
        offer(vm, chat(*clean))
        vm.chooseDestination(Destination.NewChat)
        advanceUntilIdle()
        vm.openSave()
        vm.save()
        advanceUntilIdle()
        val id = vm.state.value.saved!!.chatId
        vm.back()

        shelf.plan = SavePlan.AlreadySaved
        offer(vm, chat(*clean), Destination.Existing(id))
        assertEquals("preset destination skips the question", Screen.Report, vm.state.value.screen)
        vm.openSave()
        advanceUntilIdle()
        assertEquals(SavePlan.AlreadySaved, vm.state.value.save!!.plan)
        vm.openSavedTarget()
        assertEquals(Screen.SavedChat, vm.state.value.screen)
        assertEquals(id, vm.state.value.saved!!.chatId)
    }

    @Test fun `an unclear match needs the person's choice to replace`() = runTest(dispatcher) {
        val shelf = FakeShelf()
        val vm = vm(shelf)
        offer(vm, chat(*clean))
        vm.chooseDestination(Destination.NewChat)
        advanceUntilIdle()
        vm.openSave()
        vm.save()
        advanceUntilIdle()
        val id = vm.state.value.saved!!.chatId

        shelf.plan = SavePlan.NeedsChoice
        offer(vm, chat("something else entirely", "yes"), Destination.Existing(id))
        vm.openSave()
        vm.save()
        advanceUntilIdle()
        assertEquals("not saved without a choice", Screen.SaveChat, vm.state.value.screen)
        vm.save(replace = true)
        advanceUntilIdle()
        assertTrue(shelf.lastReplace)
        assertEquals(Screen.SavedChat, vm.state.value.screen)
    }

    @Test fun `save as a separate chat imports again as a new chat`() = runTest(dispatcher) {
        val shelf = FakeShelf()
        val vm = vm(shelf)
        offer(vm, chat(*clean))
        vm.chooseDestination(Destination.NewChat)
        advanceUntilIdle()
        vm.openSave()
        vm.save()
        advanceUntilIdle()
        val id = vm.state.value.saved!!.chatId
        shelf.plan = SavePlan.NeedsChoice
        offer(vm, chat("something else entirely", "yes"), Destination.Existing(id))
        vm.openSave()
        advanceUntilIdle()
        vm.saveAsSeparateChat()
        advanceUntilIdle()
        assertEquals(Destination.NewChat, shelf.prepared.last())
        assertEquals(Screen.Report, vm.state.value.screen)
    }

    @Test fun `a deleted target is reported, not guessed`() = runTest(dispatcher) {
        val shelf = FakeShelf()
        val vm = vm(shelf)
        offer(vm, chat(*clean), Destination.Existing(ChatId.random()))
        assertEquals(Screen.ChooseDestination, vm.state.value.screen)
        assertEquals(Notice.SAVED_CHAT_GONE, vm.state.value.notice)
    }

    @Test fun `a storage problem leaves viewing possible`() = runTest(dispatcher) {
        val shelf = FakeShelf().apply { problem = ShelfProblem.KEY_LOST }
        val vm = vm(shelf)
        advanceUntilIdle()
        assertEquals(ShelfView.Problem(ShelfProblem.KEY_LOST), vm.state.value.shelf)
        offer(vm, chat(*clean))
        vm.chooseDestination(Destination.JustLook)
        advanceUntilIdle()
        assertEquals(Screen.Report, vm.state.value.screen)
    }

    @Test fun `delete and delete all`() = runTest(dispatcher) {
        val shelf = FakeShelf()
        val vm = vm(shelf)
        offer(vm, chat(*clean))
        vm.chooseDestination(Destination.NewChat)
        advanceUntilIdle()
        vm.openSave()
        vm.save()
        advanceUntilIdle()
        val id = vm.state.value.saved!!.chatId
        vm.deleteSaved(id)
        advanceUntilIdle()
        assertEquals(Screen.Home, vm.state.value.screen)
        assertEquals(Notice.DELETED, vm.state.value.notice)
        assertEquals(ShelfView.Empty, vm.state.value.shelf)

        vm.deleteAllSaved()
        advanceUntilIdle()
        assertEquals(Notice.DELETED_ALL, vm.state.value.notice)
        assertEquals(ShelfView.Empty, vm.state.value.shelf)
    }

    @Test fun `an open saved chat closes after the background timeout`() = runTest(dispatcher) {
        var now = 0L
        val shelf = FakeShelf()
        val vm = ImportViewModel(work = dispatcher, clock = { now }, shelf = shelf)
        offer(vm, chat(*clean))
        vm.chooseDestination(Destination.NewChat)
        advanceUntilIdle()
        vm.openSave()
        vm.save()
        advanceUntilIdle()
        vm.onBackground()
        now += 6 * 60_000
        vm.onForeground()
        assertNull(vm.state.value.saved)
        assertEquals(Screen.Home, vm.state.value.screen)
        assertEquals(Notice.CLOSED_FOR_PRIVACY, vm.state.value.notice)
    }
}
