package com.motionsalt.upscaler.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.motionsalt.core.*
import com.motionsalt.upscaler.BuildConfig
import com.motionsalt.upscaler.MsuApp
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.data.*
import com.motionsalt.upscaler.ui.theme.MsTheme
import com.motionsalt.upscaler.ui.theme.NavStyle
import com.motionsalt.upscaler.ui.theme.ThemeChoice
import java.io.ByteArrayOutputStream
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = MsuApp::class)
class AllScreensCoverageTest {
    @get:Rule val compose = createComposeRule()

    private fun app() = ApplicationProvider.getApplicationContext<MsuApp>()

    private fun jpeg(w: Int, h: Int, color: Int): ByteArray {
        val b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        b.eraseColor(color)
        return ByteArrayOutputStream().also { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    private fun render(
        name: String,
        theme: ThemeChoice = ThemeChoice.Dark,
        fontScale: Float = 1f,
        manualClock: Boolean = false,
        verify: () -> Unit = {},
        content: @Composable () -> Unit,
    ) {
        if (manualClock) compose.mainClock.autoAdvance = false
        try {
            compose.setContent {
                val d = LocalDensity.current.density
                CompositionLocalProvider(LocalDensity provides Density(d, fontScale)) {
                    MsTheme(theme) {
                        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { content() }
                    }
                }
            }
            if (manualClock) compose.mainClock.advanceTimeBy(200)
            verify()
            val f = File("build/outputs/ui-screens/$name.png").apply { parentFile?.mkdirs() }
            compose.onRoot().captureRoboImage(f)
            assertTrue("screenshot $name missing", f.length() > 1000)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private fun health(setup: String = "done", engine: String = "ready", gpu: Boolean = true) = Health.parse(JSONObject("""{
        "session_id":"s1",
        "gpu":${if (gpu) """{"name":"Tesla T4","mem_total_mb":15360,"mem_used_mb":4200,"util":64}""" else "null"},
        "setup":{"state":"$setup","percent":100},
        "engine":{"state":"$engine","mode":"tensorrt","message":"FP16 engine warm"},
        "disk_free_gb":48.2,
        "watchdog":"working"
    }"""))

    private fun setupStatus(state: String) = SetupStatus.parse(JSONObject("""{
        "state":"$state","percent":${if (state == "done") 100 else 42},"current_step":"deps",
        "steps":[
            {"id":"gpu","title":"Detect GPU","state":"done","percent":100,"took_s":0.04},
            {"id":"deps","title":"Install dependencies","state":"$state","percent":42,"message":"Installing TensorRT","speed_bps":12400000,
             "sub":[{"id":"numpy","title":"NumPy","state":"skipped","percent":100},{"id":"trt","title":"TensorRT","state":"$state","percent":42}],
             "error":${if (state == "failed") """{"message":"Wheel download failed (HTTP 503)","log_excerpt":["ERROR: Connection reset"]}""" else "null"}}
        ]
    }"""))

    private val noJobActions = NewJobActions({}, {}, {}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, { _, _ -> }, {}, {}, {})

    @Test fun onboardingDark() = render("onboarding-dark", ThemeChoice.Dark, verify = {
        compose.onNodeWithContentDescription("Page 1 of 3").assertExists()
        compose.onNodeWithContentDescription(app().getString(R.string.onb_skip_intro)).assertExists()
    }) { OnboardingScreen {} }

    @Test fun onboardingLight() = render("onboarding-light", ThemeChoice.Light) { OnboardingScreen {} }

    @Test fun connectIdleDark() = render("connect-idle-dark", ThemeChoice.Dark, verify = {
        compose.onNodeWithText(app().getString(R.string.go_to_colab)).assertIsDisplayed()
    }) { ConnectScreen(SessionState(), "tryclo…", {}, {}, {}, {}) }

    @Test fun connectIdleLight() = render("connect-idle-light", ThemeChoice.Light) {
        ConnectScreen(SessionState(), "tryclo…", {}, {}, {}, {})
    }

    @Test fun connectConnecting() = render("connect-connecting", ThemeChoice.Dark, manualClock = true, verify = {
        compose.onNodeWithText(app().getString(R.string.connect_from_colab)).assertExists()
    }) { ConnectScreen(SessionState(phase = Phase.Connecting, fromDeepLink = true), null, {}, {}, {}, {}) }

    @Test fun connectError() = render("connect-error", ThemeChoice.Dark, verify = {
        compose.onAllNodesWithText(app().getString(R.string.err_unreachable)).onFirst().assertExists()
    }) { ConnectScreen(SessionState(issue = ConnectIssue.Unreachable), null, {}, {}, {}, {}) }

    @Test fun connect200Pct() = render("connect-200pct", ThemeChoice.Dark, fontScale = 2f) {
        ConnectScreen(SessionState(), null, {}, {}, {}, {})
    }

    @Test fun homeReadyDark() = render("home-ready-dark", ThemeChoice.Dark, verify = {
        compose.onNodeWithText(app().getString(R.string.hero_ready)).assertExists()
    }) { HomeScreen(SessionState(phase = Phase.Connected, health = health(), jobs = emptyList(), reachable = true), {}, {}, {}, {}, {}, {}) }

    @Test fun homeReadyLight() = render("home-ready-light", ThemeChoice.Light) {
        HomeScreen(SessionState(phase = Phase.Connected, health = health(), jobs = emptyList(), reachable = true), {}, {}, {}, {}, {}, {})
    }

    @Test fun homeReady200Pct() = render("home-ready-200pct", ThemeChoice.Dark, fontScale = 2f) {
        HomeScreen(SessionState(phase = Phase.Connected, health = health(), jobs = emptyList(), reachable = true), {}, {}, {}, {}, {}, {})
    }

    @Test fun homeUnstable() = render("home-unstable", ThemeChoice.Dark, verify = {
        compose.onNodeWithText(app().getString(R.string.home_unstable)).assertExists()
    }) {
        HomeScreen(SessionState(phase = Phase.Connected, health = health(), jobs = emptyList(), reachable = false, failures = 2, beat = Beat(14.0, 35, System.currentTimeMillis())), {}, {}, {}, {}, {}, {})
    }

    @Test fun setupRunningDark() = render("setup-running-dark", ThemeChoice.Dark, manualClock = true) {
        SetupScreen(SessionState(phase = Phase.Connected, health = health(setup = "running"), setup = setupStatus("running"), reachable = true, latestLine = "Downloading wheel tensorrt"), {}, {}, {})
    }

    @Test fun setupRunningLight() = render("setup-running-light", ThemeChoice.Light, manualClock = true) {
        SetupScreen(SessionState(phase = Phase.Connected, health = health(setup = "running"), setup = setupStatus("running"), reachable = true, latestLine = "Downloading wheel tensorrt"), {}, {}, {})
    }

    @Test fun setupFailed() = render("setup-failed-screen", ThemeChoice.Dark, verify = {
        compose.onNodeWithText("Wheel download failed (HTTP 503)").assertExists()
    }) {
        SetupScreen(SessionState(phase = Phase.Connected, health = health(setup = "failed"), setup = setupStatus("failed"), reachable = true), {}, {}, {})
    }

    @Test fun newJobSourceLoading() = render("newjob-source-loading", ThemeChoice.Dark, manualClock = true, verify = {
        compose.onNodeWithText(app().getString(R.string.job_cancel_source)).assertExists()
    }) {
        val srcLoading = WorkState(
            caps = Loadable.Loading,
            url = "https://example.com/clip.mp4",
            sourceBusy = true,
            source = Source("s1", "https://example.com/clip.mp4", "downloading", 45.0, null, null, 4_200_000.0, 12.0, null, "clip.mp4", null),
        )
        NewJobScreen(srcLoading, true, noJobActions)
    }

    @Test fun newJobPreviewError() = render("newjob-preview-error", ThemeChoice.Dark, manualClock = true, verify = {
        compose.onNodeWithText("Out of memory on the GPU").assertExists()
    }) {
        val prevErr = WorkState(
            caps = Loadable.Ready(Capabilities.parse(JSONObject("""{"groups":[],"controls":[],"presets":[],"features":{}}"""))),
            url = "https://example.com/clip.mp4",
            source = Source("s1", "https://example.com/clip.mp4", "ready", 100.0, null, null, null, null, null, "clip.mp4", SourceMeta("video", 1280, 720, 24.0, 10.0, "h264", 10_000_000, true, 240)),
            frame = jpeg(640, 360, 0xFF336699.toInt()),
            preview = PreviewState.Failed("Out of memory on the GPU", retryable = true),
        )
        NewJobScreen(prevErr, true, noJobActions)
    }

    @Test fun settingsDark() = render("settings-dark", ThemeChoice.Dark, verify = {
        compose.onNodeWithText(app().getString(R.string.set_nav_style)).assertIsDisplayed()
        compose.onNodeWithText(NavStyle.Floating.label).assertIsDisplayed()
        compose.onNodeWithText(app().getString(R.string.about_model)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(app().getString(R.string.about_version, BuildConfig.VERSION_NAME)).performScrollTo().assertIsDisplayed()
    }) {
        SettingsScreen(AppViewModel(app(), SavedStateHandle()), SessionState(phase = Phase.Connected, health = health(), reachable = true), {}, {})
    }

    @Test fun shellFloatingDark() {
        val vm = AppViewModel(app(), SavedStateHandle()).apply { selectNavStyle(NavStyle.Floating) }
        render("shell-floating-dark", ThemeChoice.Dark, verify = {
            compose.onNodeWithTag("floating_nav_bar").assertIsDisplayed()
            compose.onNodeWithTag("nav_tab_${Dest.Jobs.name}").performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("nav_tab_${Dest.Jobs.name}").assertIsSelected()
            compose.onNodeWithText(app().getString(R.string.jobs_empty_title)).assertIsDisplayed()
            assertTrue("expected Jobs tab", vm.dest == Dest.Jobs)
        }) {
            Shell(vm, SessionState(phase = Phase.Connected, health = health(), jobs = emptyList(), reachable = true))
        }
    }

    @Test fun shellFloatingLight() {
        val vm = AppViewModel(app(), SavedStateHandle()).apply {
            selectNavStyle(NavStyle.Floating)
            go(Dest.Settings)
        }
        render("shell-floating-light", ThemeChoice.Light, verify = {
            compose.onNodeWithTag("floating_nav_bar").assertIsDisplayed()
            compose.onNodeWithText(NavStyle.Floating.label).assertIsSelected()
        }) {
            Shell(vm, SessionState(phase = Phase.Connected, health = health(), jobs = emptyList(), reachable = true))
        }
    }

    @Test fun shellFloating200Pct() {
        val vm = AppViewModel(app(), SavedStateHandle()).apply { selectNavStyle(NavStyle.Floating) }
        render("shell-floating-200pct", ThemeChoice.Dark, fontScale = 2f, verify = {
            compose.onNodeWithTag("floating_nav_bar").assertIsDisplayed()
        }) {
            Shell(vm, SessionState(phase = Phase.Connected, health = health(), jobs = emptyList(), reachable = true))
        }
    }

    @Test fun settingsSwitchesToFloatingBar() {
        val vm = AppViewModel(app(), SavedStateHandle()).apply {
            selectNavStyle(NavStyle.Docked)
            go(Dest.Settings)
        }
        render("settings-floating-toggle", ThemeChoice.Dark, verify = {
            compose.onNodeWithText(NavStyle.Floating.label).performClick()
            compose.waitForIdle()
            compose.onNodeWithTag("floating_nav_bar").assertIsDisplayed()
            assertTrue("expected Floating navStyle", vm.navStyle == NavStyle.Floating)
        }) {
            Shell(vm, SessionState(phase = Phase.Connected, health = health(), jobs = emptyList(), reachable = true))
        }
    }

    @Test fun settingsLight() = render("settings-light", ThemeChoice.Light) {
        SettingsScreen(AppViewModel(app(), SavedStateHandle()), SessionState(phase = Phase.Connected, health = health(), reachable = true), {}, {})
    }

    @Test fun settings200Pct() = render("settings-200pct", ThemeChoice.Dark, fontScale = 2f) {
        SettingsScreen(AppViewModel(app(), SavedStateHandle()), SessionState(phase = Phase.Connected, health = health(), reachable = true), {}, {})
    }

    @Test fun selfTestDone() = render("selftest-done", ThemeChoice.Dark, verify = {
        compose.onAllNodesWithText("GPU available").onFirst().assertExists()
    }) {
        val stDone = SelfTestStatus.parse(JSONObject("""{"state":"done","summary":"1 check failed","checks":[
            {"id":"gpu","title":"GPU available","state":"pass","message":"Tesla T4","took_s":0.2},
            {"id":"ffmpeg","title":"FFmpeg","state":"fail","message":"Not found"}
        ]}"""))
        SelfTestScreen(SelfTestUi(status = stDone), {}, {})
    }

    @Test fun sessionEndedScreen() = render("session-ended-screen", ThemeChoice.Dark, verify = {
        compose.onNodeWithText(app().getString(R.string.ended_still_cant)).assertExists()
    }) { SessionEndedScreen(SessionState(phase = Phase.Ended, reconnectFailed = true), {}, {}) }

    @Test fun disconnectedScreen() = render("disconnected-screen", ThemeChoice.Light, verify = {
        compose.onNodeWithText(app().getString(R.string.disc_title)).assertExists()
    }) { DisconnectedScreen(true, {}, {}) }
}
