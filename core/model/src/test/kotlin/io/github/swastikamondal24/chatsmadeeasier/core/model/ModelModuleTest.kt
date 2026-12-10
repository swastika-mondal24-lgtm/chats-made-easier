package io.github.swastikamondal24.chatsmadeeasier.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Smoke test: proves that unit tests in this module compile, run locally and
 * run in CI. It is deleted together with [ModelModule] in Phase 1.
 */
class ModelModuleTest {
    @Test
    fun moduleNameIsStable() {
        assertEquals("core-model", ModelModule.NAME)
    }
}
