package io.github.swastikamondal24.chatsmadeeasier.importing

import io.github.swastikamondal24.chatsmadeeasier.core.assist.Names
import io.github.swastikamondal24.chatsmadeeasier.core.assist.TextGenerator
import io.github.swastikamondal24.chatsmadeeasier.core.cloud.CloudException
import io.github.swastikamondal24.chatsmadeeasier.core.cloud.CloudProvider
import io.github.swastikamondal24.chatsmadeeasier.core.cloud.SendMode
import io.github.swastikamondal24.chatsmadeeasier.core.ingestion.ImportSource
import io.github.swastikamondal24.chatsmadeeasier.core.llm.GenerateOptions
import io.github.swastikamondal24.chatsmadeeasier.core.llm.InstallResult
import io.github.swastikamondal24.chatsmadeeasier.core.llm.KnownModels
import io.github.swastikamondal24.chatsmadeeasier.core.llm.LocalModel
import io.github.swastikamondal24.chatsmadeeasier.core.llm.ModelSpec
import io.github.swastikamondal24.chatsmadeeasier.core.model.Alias
import io.github.swastikamondal24.chatsmadeeasier.model.ModelFile
import io.github.swastikamondal24.chatsmadeeasier.model.ModelManager
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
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
 * Step 13: Assist in the view model, against a fake model that records every
 * prompt. Checks the privacy rule end to end: names typed by the person and
 * names in the chat never reach the model; tags do.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AssistFlowTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private class FakeModel(private val reply: (String) -> String) : LocalModel {
        val prompts = ArrayList<String>()
        val options = ArrayList<GenerateOptions>()
        var closed = false
        var cancelled = false
        override val backend = "CPU"

        override fun generate(prompt: String, options: GenerateOptions): Flow<String> {
            prompts += prompt
            this.options += options
            return flowOf(*reply(prompt).chunked(4).toTypedArray())
        }

        override fun cancel() {
            cancelled = true
        }

        override fun close() {
            closed = true
        }
    }

    private class FakeModels(val model: FakeModel?) : ModelManager {
        override val available = true
        var loads = 0

        override suspend fun installed(): ModelSpec? = model?.let { KnownModels.GEMMA_4_E2B }

        override suspend fun install(file: ModelFile, onProgress: (Long) -> Unit, isCancelled: () -> Boolean) =
            InstallResult.Failed

        override suspend fun delete() = true

        override suspend fun speedCheck() = null

        override suspend fun load(): LocalModel? {
            loads++
            return model
        }
    }

    private class Bytes(private val bytes: ByteArray) : ImportSource {
        override val reopenable = true

        override fun open(): InputStream = ByteArrayInputStream(bytes)
    }

    /** A synthetic Hinglish project chat between two made-up people. */
    private val chat = Bytes(
        listOf(
            "Asha Rao: report kab submit karna hai?",
            "Ravi Kumar: friday 5 pm tak",
            "Asha Rao: graphs main bana dungi",
            "Ravi Kumar: theek hai, tables mere"
        ).mapIndexed { i, t -> "%02d/04/2026, 10:%02d - %s\n".format(13 + i, i, t) }.joinToString("").toByteArray()
    )

    private fun TestScope.openChat(
        models: ModelManager,
        source: ImportSource = chat,
        cloud: CloudAccess = CloudAccess.NONE
    ): ImportViewModel {
        val vm = ImportViewModel(work = dispatcher, models = models, cloud = cloud)
        vm.offer(source)
        advanceUntilIdle()
        vm.chooseDestination(Destination.JustLook)
        advanceUntilIdle()
        vm.open(Screen.Conversation)
        vm.openAssist()
        advanceUntilIdle()
        return vm
    }

    @Test fun `ask sends tags, shows sources, and closes the model on leaving`() = runTest(dispatcher) {
        val model = FakeModel { "PERSON_1 makes the graphs [3]." }
        val vm = openChat(FakeModels(model))
        assertEquals(Screen.Assist, vm.state.value.screen)
        assertEquals(AssistModel.READY, vm.state.value.assist!!.model)
        assertEquals(2, vm.state.value.assist!!.members.size)

        vm.setAssistQuestion("Who makes graphs, Asha or Ravi?")
        vm.runAssist()
        advanceUntilIdle()
        val prompt = model.prompts.single()
        assertFalse("names never reach the model", prompt.contains("Asha") || prompt.contains("Ravi"))
        assertTrue(prompt.contains("PERSON_"))
        val answer = vm.state.value.assist!!.answer!!
        assertEquals(listOf(3), answer.sources.map { it.first })
        assertFalse(vm.state.value.assist!!.running)

        assertTrue(vm.back())
        assertEquals(Screen.Conversation, vm.state.value.screen)
        assertTrue("leaving Assist frees the model", model.closed)
        assertTrue("results stay while the chat is open", vm.state.value.assist!!.answer != null)
    }

    @Test fun `work is shared without a model, and closing the chat drops Assist`() = runTest(dispatcher) {
        val vm = openChat(FakeModels(null))
        assertEquals(AssistModel.MISSING, vm.state.value.assist!!.model)
        vm.setAssistTab(AssistTab.SHARE)
        vm.setAssistTasks("slides\nreport\ndemo")
        vm.shareWork()
        advanceUntilIdle()
        val split = vm.state.value.assist!!.split!!
        assertEquals(3, split.assignments.sumOf { it.tasks.size })
        assertEquals(2, split.assignments.size)

        vm.toggleAssistExcluded(split.assignments.first().member)
        vm.shareWork()
        advanceUntilIdle()
        assertEquals(1, vm.state.value.assist!!.split!!.assignments.size)

        vm.closeChat()
        assertNull("Assist results are private to the chat", vm.state.value.assist)
    }

    @Test fun `people questions, a timetable and found tasks work without a model`() = runTest(dispatcher) {
        val vm = openChat(FakeModels(null))
        vm.setAssistQuestion("who is most responsible")
        assertTrue(vm.state.value.assist!!.aboutPeople)
        vm.runAssist()
        advanceUntilIdle()
        val ranking = vm.state.value.assist!!.answer!!.people!!
        assertEquals("only Asha Rao promised anything (the graphs)", 1, ranking.standings.size)

        vm.setAssistTab(AssistTab.TIMETABLE)
        vm.setAssistRequest("deadlines")
        vm.runAssist()
        advanceUntilIdle()
        val table = vm.state.value.assist!!.timetable!!
        assertTrue(table.fromChat)
        assertEquals(java.time.LocalTime.of(17, 0), table.slots.first().start)

        vm.setAssistTab(AssistTab.SHARE)
        vm.setAssistTasks("graphs\ntables")
        vm.findAssistTasks()
        advanceUntilIdle()
        assertTrue(vm.state.value.assist!!.tasks.startsWith("graphs\ntables\nreport kab submit karna hai"))
        vm.setAssistTasks("graphs\ntables")
        vm.shareWork()
        advanceUntilIdle()
        val split = vm.state.value.assist!!.split!!
        val asha = split.assignments.first { "graphs" in it.tasks }
        assertEquals(
            io.github.swastikamondal24.chatsmadeeasier.core.assist.Why.CLAIMED,
            asha.reasons[asha.tasks.indexOf("graphs")].why
        )
        val other = split.assignments.first { it.member != asha.member }.member
        vm.moveAssistTask("graphs", other)
        assertTrue("graphs" in vm.state.value.assist!!.split!!.assignments.first { it.member == other }.tasks)
    }

    @Test fun `one task is broken into subtasks by the model and shared out`() = runTest(dispatcher) {
        val model = FakeModel { "1. Collect the data\n2. Make the graphs\n3. Write the summary" }
        val vm = openChat(FakeModels(model))
        vm.setAssistTab(AssistTab.SHARE)
        vm.setAssistGoal("finish the lab report")
        vm.setAssistCriterion(io.github.swastikamondal24.chatsmadeeasier.core.assist.Criterion.EVEN)
        vm.splitAssistGoal()
        advanceUntilIdle()
        val view = vm.state.value.assist!!
        assertEquals("Collect the data\nMake the graphs\nWrite the summary", view.tasks)
        assertEquals(3, view.split!!.assignments.sumOf { it.tasks.size })
        assertFalse(view.running)
        assertFalse(model.prompts.single().contains("Asha") || model.prompts.single().contains("Ravi"))
    }

    @Test fun `replies are written as me and decisions map to messages`() = runTest(dispatcher) {
        val model =
            FakeModel { p -> if (p.contains("decision")) "[2] | Report due Friday 5 pm" else "1. haan\n2. ok\n3. done" }
        val vm = openChat(FakeModels(model))
        val me = vm.state.value.assist!!.members.first()
        vm.setAssistMe(me)
        vm.setAssistTab(AssistTab.REPLY)
        vm.runAssist()
        advanceUntilIdle()
        assertEquals(listOf("haan", "ok", "done"), vm.state.value.assist!!.replies)
        assertTrue(model.prompts.last().contains("${me.value} (the person using this app)"))

        vm.setAssistTab(AssistTab.DECISIONS)
        vm.runAssist()
        advanceUntilIdle()
        val timeline = vm.state.value.assist!!.timeline!!
        assertEquals(1, timeline.decisions.size)
        assertEquals(1, timeline.read)
    }

    @Test fun `mood works without a model, from words and emoji only`() = runTest(dispatcher) {
        val vm = openChat(FakeModels(null))
        assertEquals(AssistModel.MISSING, vm.state.value.assist!!.model)
        vm.setAssistTab(AssistTab.MOOD)
        vm.runAssist()
        advanceUntilIdle()
        val mood = vm.state.value.assist!!.mood!!
        assertEquals(4, mood.labelled)
        assertEquals(0, mood.checkedByModel)
        assertFalse(vm.state.value.assist!!.running)
    }

    @Test fun `mood with the model sends tags only and samples for a list`() = runTest(dispatcher) {
        val model = FakeModel { p -> if (p.contains("Label the feeling")) "[1] | worried | 2" else "" }
        val vm = openChat(FakeModels(model))
        vm.setAssistTab(AssistTab.MOOD)
        vm.runAssist()
        advanceUntilIdle()
        val mood = vm.state.value.assist!!.mood!!
        assertEquals(1, mood.checkedByModel)
        val prompt = model.prompts.single()
        assertFalse("names never reach the model", prompt.contains("Asha") || prompt.contains("Ravi"))
        assertEquals(0.1, model.options.single().temperature, 0.0001)
        assertEquals(700, model.options.single().maxOutputTokens)
    }

    @Test fun `a reply that loops is cut and the model stopped`() = runTest(dispatcher) {
        val loop = "PERSON_1 makes the graphs [3] and PERSON_2 the tables [4]. ".repeat(20)
        val model = FakeModel { loop }
        val vm = openChat(FakeModels(model))
        vm.setAssistQuestion("who makes graphs")
        vm.runAssist()
        advanceUntilIdle()
        val answer = vm.state.value.assist!!.answer!!
        assertTrue(answer.text.length < loop.trim().length / 2)
        assertTrue(model.cancelled)
    }

    @Test fun `no Assist while messages still need review`() = runTest(dispatcher) {
        val vm = ImportViewModel(work = dispatcher, models = FakeModels(FakeModel { "" }))
        val spelledPhone = "call me on nine eight seven six five four three two one zero"
        vm.offer(Bytes("13/04/2026, 10:00 - Asha Rao: $spelledPhone\n".toByteArray()))
        advanceUntilIdle()
        vm.chooseDestination(Destination.JustLook)
        advanceUntilIdle()
        vm.openAssist()
        assertNull(vm.state.value.assist)
        assertFalse(vm.state.value.screen == Screen.Assist)
    }

    // ---- step 13c: links come back, the model never sees them ---------------

    private val withLink = Bytes(
        listOf(
            "Asha Rao: notes kahan hai?",
            "Ravi Kumar: notes yaha hai https://example.com/r/physics",
            "Asha Rao: thanks Ravi"
        ).mapIndexed { i, t -> "%02d/04/2026, 10:%02d - %s\n".format(13 + i, i, t) }.joinToString("").toByteArray()
    )

    @Test fun `a links question reaches the link and the answer can show it`() = runTest(dispatcher) {
        // The model writes the tag loosely ("Url 1"), as small models do.
        val model = FakeModel { "The notes are at Url 1 [2], sent by Person 2." }
        val vm = openChat(FakeModels(model), withLink)
        vm.setAssistQuestion("send me the notes link")
        vm.runAssist()
        advanceUntilIdle()
        val prompt = model.prompts.single()
        assertFalse("the link never reaches the model", prompt.contains("example.com"))
        assertTrue(prompt.contains("URL_1"))
        val view = vm.state.value.assist!!
        assertEquals(
            "The notes are at https://example.com/r/physics [2], sent by Ravi Kumar.",
            Names.restore(view.answer!!.text, view.values)
        )
    }

    /** A cloud setting with a fake model; [key] false means no key saved. */
    private class FakeCloud(val key: Boolean = true, val reply: (String) -> String) : CloudAccess {
        val prompts = mutableListOf<String>()
        var choice: CloudChoice? = CloudChoice(CloudProvider.CLAUDE, SendMode.MASKED)

        override fun current(): CloudChoice? = choice

        override fun generator(choice: CloudChoice, values: Map<Alias, String>): TextGenerator? = if (!key) {
            null
        } else {
            TextGenerator { prompt, _, onPiece ->
                prompts += prompt
                reply(prompt).also(onPiece)
            }
        }
    }

    @Test fun `cloud AI asks once per chat before anything is sent, and needs no local model`() = runTest(dispatcher) {
        val cloud = FakeCloud { "PERSON_1 makes the graphs [3]." }
        val local = FakeModels(FakeModel { "local" })
        val vm = openChat(local, cloud = cloud)
        val view = { vm.state.value.assist!! }
        assertEquals(AssistModel.READY, view().model)
        assertEquals(cloud.choice, view().cloud)
        assertEquals("no local model is loaded", 0, local.loads)

        vm.setAssistQuestion("who makes the graphs?")
        vm.runAssist()
        advanceUntilIdle()
        assertTrue(view().cloudAsk)
        assertTrue("nothing is sent before the person agrees", cloud.prompts.isEmpty())
        vm.refuseCloud()
        assertFalse(view().cloudAsk)
        assertTrue(cloud.prompts.isEmpty())

        vm.runAssist()
        vm.allowCloud()
        advanceUntilIdle()
        val prompt = cloud.prompts.single()
        assertFalse("masked: no names", prompt.contains("Asha") || prompt.contains("Ravi"))
        assertEquals(listOf(3), view().answer!!.sources.map { it.first })

        vm.setAssistQuestion("and the tables?")
        vm.runAssist()
        advanceUntilIdle()
        assertFalse("asked once per open chat", view().cloudAsk)
        assertEquals(2, cloud.prompts.size)
    }

    @Test fun `cloud failures are named, and no key means nothing is sent`() = runTest(dispatcher) {
        val noKey = openChat(FakeModels(null), cloud = FakeCloud(key = false) { "" })
        noKey.setAssistQuestion("when is it due?")
        noKey.runAssist()
        advanceUntilIdle()
        assertEquals(CloudException.Kind.NO_KEY, noKey.state.value.assist!!.cloudError)
        assertFalse(noKey.state.value.assist!!.cloudAsk)

        val refused =
            openChat(FakeModels(null), cloud = FakeCloud { throw CloudException(CloudException.Kind.LOOKS_PRIVATE) })
        refused.setAssistQuestion("when is it due?")
        refused.runAssist()
        refused.allowCloud()
        advanceUntilIdle()
        val view = refused.state.value.assist!!
        assertTrue(view.failed)
        assertEquals(CloudException.Kind.LOOKS_PRIVATE, view.cloudError)
        assertFalse(view.running)
    }
}
