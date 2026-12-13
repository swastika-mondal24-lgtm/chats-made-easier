package io.github.swastikamondal24.chatsmadeeasier.importing

import io.github.swastikamondal24.chatsmadeeasier.core.analysis.AnalysisMessage
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.FindFilter
import io.github.swastikamondal24.chatsmadeeasier.core.analysis.Period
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
        var lastExtras: SaveExtras? = null
        val renamed = HashMap<ChatId, String>()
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
            extras: SaveExtras
        ): SaveOutcome {
            if (plan is SavePlan.NeedsChoice && !replace) return SaveOutcome.NotSaved(plan)
            if (plan is SavePlan.AlreadySaved || plan is SavePlan.NothingNew) return SaveOutcome.NotSaved(plan)
            lastSaved = conversation
            lastNames = extras.memberNames
            lastExtras = extras
            lastReplace = replace
            val id = (prepared.destination as? Destination.Existing)?.chatId ?: ChatId.random()
            stored[id] = conversation.messages.map {
                SavedMessage(it.sequence, it.dateTime, it.senderAlias, it.kind, it.maskedText)
            }
            val title = extras.chatName ?: "Asha Rao, Ravi Kumar"
            list.value =
                listOf(
                    SavedChatSummary(
                        id,
                        title,
                        Instant.EPOCH,
                        conversation.messages.size,
                        2,
                        false,
                        extras.chatName
                    )
                ) +
                list.value.filter { it.chatId != id }
            return SaveOutcome.Saved(id, conversation.messages.size, 0, replace)
        }

        override suspend fun page(chatId: ChatId, fromSequence: Long, limit: Int): List<SavedMessage>? =
            stored[chatId]?.filter { it.sequence >= fromSequence }?.take(limit)

        override suspend fun memberNames(chatId: ChatId) = lastNames

        override suspend fun shownValues(chatId: ChatId) = lastExtras?.shownValues.orEmpty()

        override suspend fun rename(chatId: ChatId, name: String): Boolean {
            renamed[chatId] = name
            list.value = list.value.map {
                if (it.chatId !=
                    chatId
                ) {
                    it
                } else {
                    it.copy(title = name.ifBlank { "Asha Rao, Ravi Kumar" }, customName = name.ifBlank { null })
                }
            }
            return true
        }

        override suspend fun allMessages(chatId: ChatId): List<AnalysisMessage>? = stored[chatId]?.map {
            AnalysisMessage(it.sequence, it.dateTime, it.senderAlias, it.kind, it.maskedText)
        }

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

    // ---- step 11: statistics and search -------------------------------------------

    private fun TestScope.saveNew(vm: ImportViewModel, shelf: FakeShelf, vararg texts: String): ChatId {
        offer(vm, chat(*texts))
        vm.chooseDestination(Destination.NewChat)
        advanceUntilIdle()
        shelf.plan = SavePlan.New(texts.size)
        vm.openSave()
        advanceUntilIdle()
        vm.save()
        advanceUntilIdle()
        return vm.state.value.saved!!.chatId
    }

    @Test fun `statistics of a checked temporary chat, and back returns to it`() = runTest(dispatcher) {
        val vm = vm(FakeShelf())
        offer(vm, chat(*clean))
        vm.chooseDestination(Destination.JustLook)
        advanceUntilIdle()
        assertEquals(Screen.Report, vm.state.value.screen)
        vm.openStatistics()
        advanceUntilIdle()
        val stats = vm.state.value.stats!!
        assertEquals(Screen.Statistics, vm.state.value.screen)
        assertFalse(stats.loading)
        assertEquals(clean.size, stats.stats!!.messages)
        assertEquals(setOf("Asha Rao", "Ravi Kumar"), stats.names.values.toSet())
        assertTrue(vm.back())
        assertEquals(Screen.Report, vm.state.value.screen)
    }

    @Test fun `no statistics while messages still need review`() = runTest(dispatcher) {
        val vm = vm(FakeShelf())
        offer(vm, chat(spelledPhone, *clean))
        vm.chooseDestination(Destination.JustLook)
        advanceUntilIdle()
        vm.openStatistics()
        advanceUntilIdle()
        assertEquals(Screen.Report, vm.state.value.screen)
        assertNull(vm.state.value.stats)
    }

    @Test fun `saved chat statistics, then closing the chat drops them`() = runTest(dispatcher) {
        val shelf = FakeShelf()
        val vm = vm(shelf)
        saveNew(vm, shelf, *clean)
        vm.openStatistics()
        advanceUntilIdle()
        assertEquals(clean.size, vm.state.value.stats!!.stats!!.messages)
        assertTrue(vm.back())
        assertEquals(Screen.SavedChat, vm.state.value.screen)
        assertTrue(vm.back())
        assertEquals(Screen.Home, vm.state.value.screen)
        assertNull("statistics are private: dropped with the chat", vm.state.value.stats)
    }

    @Test fun `a saved chat that needs checking is not analysed`() = runTest(dispatcher) {
        val shelf = FakeShelf()
        val vm = vm(shelf)
        val id = saveNew(vm, shelf, *clean)
        vm.back()
        shelf.list.value = shelf.list.value.map { it.copy(needsCheck = true) }
        advanceUntilIdle()
        vm.openSavedChat(id)
        advanceUntilIdle()
        vm.openStatistics()
        advanceUntilIdle()
        val stats = vm.state.value.stats!!
        assertTrue(stats.needsCheck)
        assertNull(stats.stats)
    }

    @Test fun `search finds words and a member's name, newest first, and opens a result in context`() = runTest(
        dispatcher
    ) {
        val shelf = FakeShelf()
        val vm = vm(shelf)
        val texts = (1..12).map { "message $it about class" }.toTypedArray() +
            arrayOf("meet at the station?", "Ravi Kumar is at the station", "done")
        saveNew(vm, shelf, *texts)
        vm.openSearch()
        assertEquals(Screen.Search, vm.state.value.screen)
        assertNull("nothing to search for yet", vm.state.value.find!!.results)
        vm.setFindQuery("station")
        vm.runFind()
        advanceUntilIdle()
        val found = vm.state.value.find!!.results!!
        assertEquals(2, found.size)
        assertTrue("newest first", found[0].sequence > found[1].sequence)

        // Filters: questions only, then one sender only.
        vm.setFindFilter(FindFilter.QUESTIONS)
        advanceUntilIdle()
        assertEquals(listOf(12L), vm.state.value.find!!.results!!.map { it.sequence })
        vm.setFindFilter(FindFilter.ALL)
        val members = vm.state.value.find!!.members
        assertEquals(2, members.size)
        vm.setFindSender(members[1])
        advanceUntilIdle()
        assertEquals(listOf(13L), vm.state.value.find!!.results!!.map { it.sequence })
        vm.setFindSender(null)

        // "ravi" is not in the masked text, but Ravi Kumar's tag is.
        vm.setFindQuery("ravi")
        vm.runFind()
        advanceUntilIdle()
        val byName = vm.state.value.find!!.results!!
        assertEquals(1, byName.size)
        assertTrue(byName[0].maskedText.contains("PERSON_"))

        vm.openFindResult(byName[0].sequence)
        advanceUntilIdle()
        assertEquals(Screen.SavedChat, vm.state.value.screen)
        val v = vm.state.value.saved!!
        assertEquals(byName[0].sequence, v.focus)
        assertEquals(byName[0].sequence - 5, v.startSequence)
        assertEquals(v.startSequence, v.messages.first().sequence)
        vm.savedFromStart()
        advanceUntilIdle()
        assertEquals(0L, vm.state.value.saved!!.messages.first().sequence)
        assertTrue(vm.back())
        assertEquals(Screen.Home, vm.state.value.screen)
        assertNull("search is private: dropped with the chat", vm.state.value.find)
    }

    @Test fun `a temporary chat can be searched and scrolls to the result`() = runTest(dispatcher) {
        val vm = vm(FakeShelf())
        offer(vm, chat(*clean))
        vm.chooseDestination(Destination.JustLook)
        advanceUntilIdle()
        vm.open(Screen.Conversation)
        vm.openSearch()
        vm.setFindQuery("clock")
        vm.runFind()
        advanceUntilIdle()
        val hit = vm.state.value.find!!.results!!.single()
        vm.openFindResult(hit.sequence)
        assertEquals(Screen.Conversation, vm.state.value.screen)
        assertEquals(hit.sequence, vm.state.value.conversationFocus)
        vm.conversationFocusShown()
        assertNull(vm.state.value.conversationFocus)
    }

    @Test fun `mentions of you need you to say who you are`() = runTest(dispatcher) {
        val vm = vm(FakeShelf())
        offer(vm, chat("hi all", "Asha Rao can you bring the notes?", "yes", "fee is Rs 200 by 14/05"))
        vm.chooseDestination(Destination.JustLook)
        advanceUntilIdle()
        vm.openStatistics()
        advanceUntilIdle()
        val stats = vm.state.value.stats!!
        assertNull(stats.found?.mentions)
        val found = stats.found!!
        assertEquals(1, found.questions)
        assertEquals(1, found.money)
        assertEquals(1, found.dates)
        val asha = stats.members.first { stats.names[it] == "Asha Rao" }
        vm.setMe(asha)
        advanceUntilIdle()
        assertEquals(1, vm.state.value.stats!!.found!!.mentions)
        vm.openSearch(FindFilter.MENTIONS)
        advanceUntilIdle()
        assertEquals(listOf(1L), vm.state.value.find!!.results!!.map { it.sequence })
        vm.setStatsPeriod(Period.DAY)
        advanceUntilIdle()
        assertEquals(asha, vm.state.value.find!!.me)
    }

    @Test fun `a saved chat that needs checking can still be searched`() = runTest(dispatcher) {
        val shelf = FakeShelf()
        val vm = vm(shelf)
        val id = saveNew(vm, shelf, *clean)
        vm.back()
        shelf.list.value = shelf.list.value.map { it.copy(needsCheck = true) }
        advanceUntilIdle()
        vm.openSavedChat(id)
        advanceUntilIdle()
        vm.openSearch()
        vm.setFindQuery("station")
        vm.runFind()
        advanceUntilIdle()
        assertEquals(1, vm.state.value.find!!.results!!.size)
    }

    // ---- step 13c: the chat's own name, links kept --------------------------

    @Test fun `a new chat can get its own name, keeps its links, and can be renamed`() = runTest(dispatcher) {
        val shelf = FakeShelf()
        val vm = vm(shelf)
        offer(vm, chat("notes are here https://example.com/r/physics", *clean))
        vm.chooseDestination(Destination.NewChat)
        advanceUntilIdle()
        shelf.plan = SavePlan.New(clean.size + 1)
        vm.openSave()
        advanceUntilIdle()
        val save = vm.state.value.save!!
        assertEquals(1, save.links)
        assertEquals("Asha Rao, Ravi Kumar", save.defaultTitle)

        vm.setSaveName("  Physics group ")
        vm.save()
        advanceUntilIdle()
        val extras = shelf.lastExtras!!
        assertEquals("Physics group", extras.chatName)
        assertEquals(listOf("https://example.com/r/physics"), extras.shownValues.values.toList())
        assertTrue("members' names go with the members", extras.shownValues.keys.none { it in extras.memberNames })
        val saved = vm.state.value.saved!!
        assertEquals("Physics group", saved.title)
        assertTrue("the open chat can show the link", "https://example.com/r/physics" in saved.values.values)

        vm.renameSaved("Lab group")
        advanceUntilIdle()
        assertEquals("Lab group", shelf.renamed[saved.chatId])
        assertEquals("Lab group", vm.state.value.saved!!.title)
        assertEquals("Lab group", vm.state.value.saved!!.customName)
    }

    @Test fun `without a name the chat keeps the members' names as its title`() = runTest(dispatcher) {
        val shelf = FakeShelf()
        val vm = vm(shelf)
        offer(vm, chat(*clean))
        vm.chooseDestination(Destination.NewChat)
        advanceUntilIdle()
        shelf.plan = SavePlan.New(clean.size)
        vm.openSave()
        vm.setSaveName("   ")
        vm.save()
        advanceUntilIdle()
        assertNull(shelf.lastExtras!!.chatName)
        assertEquals("Asha Rao, Ravi Kumar", vm.state.value.saved!!.title)
    }
}
