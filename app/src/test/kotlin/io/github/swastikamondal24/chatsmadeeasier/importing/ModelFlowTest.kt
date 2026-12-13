package io.github.swastikamondal24.chatsmadeeasier.importing

import io.github.swastikamondal24.chatsmadeeasier.core.llm.InstallResult
import io.github.swastikamondal24.chatsmadeeasier.core.llm.KnownModels
import io.github.swastikamondal24.chatsmadeeasier.core.llm.ModelSpec
import io.github.swastikamondal24.chatsmadeeasier.model.ModelFile
import io.github.swastikamondal24.chatsmadeeasier.model.ModelManager
import io.github.swastikamondal24.chatsmadeeasier.model.SpeedResult
import java.io.ByteArrayInputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

/** Step 12: the model screen's flow in the view model, against a fake manager (no native code). */
@OptIn(ExperimentalCoroutinesApi::class)
class ModelFlowTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)

    @After fun tearDown() = Dispatchers.resetMain()

    private class FakeModels : ModelManager {
        override val available = true
        var spec: ModelSpec? = null
        var next: InstallResult = InstallResult.Installed(KnownModels.GEMMA_4_E2B)
        var speed: SpeedResult? = SpeedResult("Gemma 4 E2B", "GPU", 3000, 400, 61, 2400, "- report due")

        override suspend fun installed() = spec

        override suspend fun install(
            file: ModelFile,
            onProgress: (Long) -> Unit,
            isCancelled: () -> Boolean
        ): InstallResult {
            onProgress(8L shl 20)
            val r = if (isCancelled()) InstallResult.Cancelled else next
            if (r is InstallResult.Installed) spec = r.spec
            return r
        }

        override suspend fun delete(): Boolean {
            spec = null
            return true
        }

        override suspend fun speedCheck() = if (spec == null) null else speed
    }

    private fun file() = ModelFile({ ByteArrayInputStream(ByteArray(1)) }, KnownModels.GEMMA_4_E2B.sizeBytes)

    @Test fun `install, speed check, delete`() = runTest(dispatcher) {
        val models = FakeModels()
        val vm = ImportViewModel(work = dispatcher, models = models)
        assertTrue(vm.hasModelSupport)
        vm.openModel()
        advanceUntilIdle()
        assertEquals(Screen.Model, vm.state.value.screen)
        assertNull(vm.state.value.model.installed)

        vm.installModel(file())
        advanceUntilIdle()
        val m = vm.state.value.model
        assertEquals(KnownModels.GEMMA_4_E2B, m.installed)
        assertNull("copy finished", m.copying)
        assertEquals(InstallResult.Installed(KnownModels.GEMMA_4_E2B), m.result)

        vm.checkModelSpeed()
        advanceUntilIdle()
        val speed = vm.state.value.model.speed!!
        assertEquals("GPU", speed.backend)
        assertEquals(30.0, speed.piecesPerSecond, 0.01)
        assertFalse(vm.state.value.model.checking)

        vm.deleteModel()
        advanceUntilIdle()
        assertNull(vm.state.value.model.installed)
        assertNull(vm.state.value.model.speed)
        assertTrue(vm.back())
        assertEquals(Screen.Home, vm.state.value.screen)
    }

    @Test fun `a refused file keeps the old state and shows why`() = runTest(dispatcher) {
        val models = FakeModels().apply { next = InstallResult.Unknown(10L, "ab".repeat(32)) }
        val vm = ImportViewModel(work = dispatcher, models = models)
        vm.openModel()
        vm.installModel(file())
        advanceUntilIdle()
        assertNull(vm.state.value.model.installed)
        assertTrue(vm.state.value.model.result is InstallResult.Unknown)
    }

    @Test fun `a speed check that cannot run says so`() = runTest(dispatcher) {
        val models = FakeModels().apply {
            spec = KnownModels.GEMMA_4_E4B
            speed = null
        }
        val vm = ImportViewModel(work = dispatcher, models = models)
        vm.openModel()
        advanceUntilIdle()
        assertEquals(KnownModels.GEMMA_4_E4B, vm.state.value.model.installed)
        vm.checkModelSpeed()
        advanceUntilIdle()
        assertTrue(vm.state.value.model.speedFailed)
    }

    @Test fun `settings shows the installed model, opens the model screen and goes back step by step`() =
        runTest(dispatcher) {
            val models = FakeModels().apply { spec = KnownModels.GEMMA_4_E2B }
            val vm = ImportViewModel(work = dispatcher, models = models)
            vm.openSettings()
            advanceUntilIdle()
            assertEquals(Screen.Settings, vm.state.value.screen)
            assertEquals(KnownModels.GEMMA_4_E2B, vm.state.value.model.installed)
            assertFalse(vm.state.value.model.loading)

            vm.openModel()
            advanceUntilIdle()
            assertEquals(Screen.Model, vm.state.value.screen)
            assertTrue(vm.back())
            assertEquals("back from the model screen returns to Settings", Screen.Settings, vm.state.value.screen)
            assertTrue(vm.back())
            assertEquals(Screen.Home, vm.state.value.screen)
        }

    @Test fun `builds without a model hide it`() {
        assertFalse(ImportViewModel(models = ModelManager.NONE).hasModelSupport)
    }
}
