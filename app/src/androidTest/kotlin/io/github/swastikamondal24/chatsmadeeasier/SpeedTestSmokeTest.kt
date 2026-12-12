package io.github.swastikamondal24.chatsmadeeasier

import android.content.Context
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.swastikamondal24.chatsmadeeasier.core.storage.KeyPolicy
import io.github.swastikamondal24.chatsmadeeasier.core.storage.SavedChatStorage
import io.github.swastikamondal24.chatsmadeeasier.core.storage.SpeedTestOnly
import io.github.swastikamondal24.chatsmadeeasier.speedtest.SpeedTest
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Step 10: proves the speed test works end to end on an emulator, with 5,000
 * messages and one run. Emulator timings are NOT the benchmark (no real CPU,
 * software keys), so nothing here is judged against the S24+ targets; the
 * numbers are only logged (tag SpeedTest) for the CI log.
 *
 * Emulators have only software-backed keys, so this test allows them; the
 * phone's own run uses the app's hardware-only policy.
 */
@RunWith(AndroidJUnit4::class)
class SpeedTestSmokeTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @OptIn(SpeedTestOnly::class)
    @Test
    fun quickRunCompletesAndLeavesNothingBehind() = runBlocking {
        val report = SpeedTest(SavedChatStorage.forSpeedTest(context, KeyPolicy(allowSoftwareKeys = true)))
            .run(SpeedTest.QUICK, runs = 1)
        Log.i("SpeedTest", report.asText(listOf("CI emulator smoke run (timings are not the benchmark)")))

        assertNull(report.problem)
        for (stage in SpeedTest.Stage.entries) assertEquals(stage.name, 1, report.times.getValue(stage).size)
        assertEquals(0, report.flagged)
        assertEquals("only the newer messages are added", SpeedTest.extraFor(SpeedTest.QUICK), report.appended)
        val left = File(context.noBackupFilesDir, "speed-test").listFiles().orEmpty().filter {
            it.isFile
        }.map { it.name }
        assertTrue("speed test files left behind: $left", left.isEmpty())
        assertFalse("not judged below 50,000 messages", report.judged)
    }
}
