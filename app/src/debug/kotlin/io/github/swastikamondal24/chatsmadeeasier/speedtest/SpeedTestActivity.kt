package io.github.swastikamondal24.chatsmadeeasier.speedtest

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.swastikamondal24.chatsmadeeasier.core.storage.KeyPolicy
import io.github.swastikamondal24.chatsmadeeasier.core.storage.SavedChatStorage
import io.github.swastikamondal24.chatsmadeeasier.core.storage.SpeedTestOnly
import io.github.swastikamondal24.chatsmadeeasier.ui.components.Muted
import io.github.swastikamondal24.chatsmadeeasier.ui.components.PrimaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.components.ScreenTitle
import io.github.swastikamondal24.chatsmadeeasier.ui.components.SecondaryButton
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.ChatsMadeEasierTheme
import io.github.swastikamondal24.chatsmadeeasier.ui.theme.Spacing
import kotlinx.coroutines.launch

/**
 * The speed test screen (step 10). Debug builds only: this file lives in
 * `app/src/debug`, a source set Gradle compiles into the debug APK and never
 * into the release APK, and `app/src/debug/AndroidManifest.xml` gives it its
 * own launcher icon ("CME speed test"). CI checks the release APK has neither.
 *
 * It uses a separate store ([SavedChatStorage.forSpeedTest]) with the same
 * hardware-key policy as the app, so the numbers include the real encrypted
 * database. The person's saved chats are never opened.
 *
 * Text here is not translated: it is a developer tool.
 */
class SpeedTestActivity : ComponentActivity() {
    private val model: SpeedTestModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            ChatsMadeEasierTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    SpeedTestScreen(model, onCopy = ::copy)
                }
            }
        }
    }

    private fun copy(text: String) {
        // Only synthetic timings and the phone model: nothing private.
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Speed test", text))
    }
}

/**
 * Keeps the run alive across rotation (a ViewModel outlives the Activity
 * being recreated, like an object owned by the app rather than the window).
 */
class SpeedTestModel(application: Application) : AndroidViewModel(application) {
    var running by mutableStateOf(false)
        private set
    var status by mutableStateOf("Not run yet. Close other apps and keep the phone on charge for steady numbers.")
        private set
    var result by mutableStateOf<String?>(null)
        private set

    @OptIn(SpeedTestOnly::class)
    fun start(messages: Int) {
        if (running) return
        running = true
        result = null
        viewModelScope.launch {
            val app = getApplication<Application>()
            val test = SpeedTest(SavedChatStorage.forSpeedTest(app, KeyPolicy()))
            val report = test.run(messages) { status = it }
            result = report.asText(deviceLines(app))
            status = if (report.problem == null) "Done." else "Stopped: ${report.problem}"
            running = false
        }
    }

    private fun deviceLines(app: Application): List<String> {
        val power = app.getSystemService(PowerManager::class.java)
        val maxHeapMb = Runtime.getRuntime().maxMemory() / (1024 * 1024)
        return listOf(
            "Chats Made Easier speed test (step 10), debug build",
            "Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "Cores: ${Runtime.getRuntime().availableProcessors()}, heap limit: $maxHeapMb MB",
            "Thermal status at end: ${thermal(power.currentThermalStatus)}, power saver: ${power.isPowerSaveMode}"
        )
    }

    private fun thermal(status: Int): String = when (status) {
        PowerManager.THERMAL_STATUS_NONE -> "none"
        PowerManager.THERMAL_STATUS_LIGHT -> "light"
        PowerManager.THERMAL_STATUS_MODERATE -> "moderate"
        PowerManager.THERMAL_STATUS_SEVERE -> "severe"
        else -> "critical ($status)"
    }
}

@Composable
private fun SpeedTestScreen(model: SpeedTestModel, onCopy: (String) -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(Spacing.screen),
        verticalArrangement = Arrangement.spacedBy(Spacing.m)
    ) {
        ScreenTitle("Speed test")
        Muted(
            "Runs a made-up chat through import, privacy check, encrypted save, opening, " +
                "adding a newer export and deleting, 3 times. Uses its own storage: your saved chats are not touched."
        )
        PrimaryButton(
            "Run with 50,000 messages",
            { model.start(SpeedTest.FULL) },
            Modifier.testTag("run_full"),
            enabled = !model.running
        )
        SecondaryButton(
            "Quick run (5,000)",
            { model.start(SpeedTest.QUICK) },
            Modifier.testTag("run_quick"),
            enabled = !model.running
        )
        Text(model.status, Modifier.testTag("speed_status"))
        model.result?.let { text ->
            SelectionContainer {
                Text(text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
            }
            PrimaryButton("Copy results", { onCopy(text) }, Modifier.testTag("copy_results"))
        }
    }
}
