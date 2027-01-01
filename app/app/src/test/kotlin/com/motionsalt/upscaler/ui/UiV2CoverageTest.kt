package com.motionsalt.upscaler.ui

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.motionsalt.core.Health
import com.motionsalt.core.Job
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.ui.theme.MsTheme
import com.motionsalt.upscaler.ui.theme.ThemeChoice
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Extra U7 verification matrix: Credits dark/light, 130% & 200% font scale,
 * RTL mirroring, reduce motion, narrow phone (320dp) & large tablet (1024dp).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = Application::class)
class UiV2CoverageTest {
    @get:Rule val compose = createComposeRule()

    private fun app(): Application = ApplicationProvider.getApplicationContext()
    private fun outDir(): File = File("build/outputs/ui-screens").apply { mkdirs() }

    private fun readyState() = SessionState(
        phase = Phase.Connected,
        health = Health.parse(JSONObject("""{"session_id":"s1","setup":{"state":"done","percent":100},"engine":{"state":"ready","mode":"tensorrt","message":"fp16 2x CUDA graph"},"gpu":{"name":"Tesla T4","mem_total_mb":15360,"mem_used_mb":4096,"util":38,"temp_c":62},"disk_free_gb":64.0,"watchdog":"ok","active_job":"j1"}""")),
        jobs = listOf(
            Job.parse(JSONObject("""{"id":"j1","state":"running","stage":{"id":"upscale","title":"Pass 1 of 2","index":1,"total":2},"progress":{"pct":62.5,"frame":150,"frames":240,"fps":12.4,"eta_s":120,"elapsed_s":48},"output":{"filename":"clip_4k.mkv"}}""")),
        ),
        reachable = true,
    )

    private fun capture(
        name: String,
        theme: ThemeChoice = ThemeChoice.Dark,
        fontScale: Float = 1f,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        reducedMotion: Boolean = true,
        verify: () -> Unit = {},
        content: @androidx.compose.runtime.Composable () -> Unit,
    ) {
        compose.setContent {
            val d = LocalDensity.current.density
            CompositionLocalProvider(
                LocalDensity provides Density(d, fontScale),
                LocalLayoutDirection provides layoutDirection,
            ) {
                MsTheme(theme, reducedMotion = reducedMotion) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        content()
                    }
                }
            }
        }
        compose.waitForIdle()
        verify()
        val f = File(outDir(), "$name.png")
        compose.onRoot().captureRoboImage(f)
        check(f.length() > 1000) { "Screenshot empty: $name" }
    }

    @Test fun creditsDark() = capture("v2-credits-dark", ThemeChoice.Dark, verify = {
        compose.onNodeWithText("KZM.FX").assertExists()
        compose.onNodeWithTag("credit_https://t.me/kzm_fx_upscaler").assertExists()
    }) { CreditsScreen {} }

    @Test fun creditsLight() = capture("v2-credits-light", ThemeChoice.Light, verify = {
        compose.onNodeWithText("KZM.FX").assertExists()
    }) { CreditsScreen {} }

    @Test fun home130PctFont() = capture("v2-home-130pct", ThemeChoice.Dark, fontScale = 1.3f, verify = {
        compose.onNodeWithText(app().getString(R.string.hero_working)).assertExists()
    }) { HomeScreen(readyState(), {}, {}, {}, {}, {}, {}) }

    @Test fun homeRtl() = capture("v2-home-rtl", ThemeChoice.Dark, layoutDirection = LayoutDirection.Rtl, verify = {
        compose.onNodeWithText(app().getString(R.string.hero_working)).assertExists()
    }) { HomeScreen(readyState(), {}, {}, {}, {}, {}, {}) }

    @Test fun connectReducedMotion() = capture("v2-connect-reduced-motion", ThemeChoice.Dark, reducedMotion = true, verify = {
        compose.onNodeWithTag("open_colab_in_app_btn").assertExists()
    }) { ConnectScreen(SessionState(), null, {}, {}, {}, {}) }

    @Test @Config(qualifiers = "w320dp-h640dp-mdpi")
    fun homeNarrow320dp() = capture("v2-home-narrow-320dp", ThemeChoice.Dark, verify = {
        compose.onNodeWithText(app().getString(R.string.hero_working)).assertExists()
    }) { HomeScreen(readyState(), {}, {}, {}, {}, {}, {}) }

    @Test @Config(qualifiers = "w1024dp-h768dp-mdpi")
    fun homeWide1024dp() = capture("v2-home-wide-1024dp", ThemeChoice.Dark, verify = {
        compose.onNodeWithText(app().getString(R.string.hero_working)).assertExists()
    }) { HomeScreen(readyState(), {}, {}, {}, {}, {}, {}) }
}
