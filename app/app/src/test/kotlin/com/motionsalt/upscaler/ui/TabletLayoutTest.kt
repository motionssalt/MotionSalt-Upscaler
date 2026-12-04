package com.motionsalt.upscaler.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.motionsalt.core.Health
import com.motionsalt.upscaler.MsuApp
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.ui.theme.MsTheme
import com.motionsalt.upscaler.ui.theme.ThemeChoice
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
@Config(sdk = [35], qualifiers = "w840dp-h480dp-mdpi", application = MsuApp::class)
class TabletLayoutTest {
    @get:Rule val compose = createComposeRule()

    @Test fun landscapeTabletUsesNavigationRail() {
        val app = ApplicationProvider.getApplicationContext<MsuApp>()
        val vm = AppViewModel(app, SavedStateHandle())
        val h = Health.parse(JSONObject("""{"session_id":"s1","gpu":{"name":"Tesla T4","mem_total_mb":15360,"mem_used_mb":2048,"util":12},"setup":{"state":"done","percent":100},"engine":{"state":"ready","mode":"tensorrt"},"disk_free_gb":55.0,"watchdog":"idle"}"""))
        val s = SessionState(phase = Phase.Connected, health = h, jobs = emptyList(), reachable = true)
        compose.setContent {
            MsTheme(ThemeChoice.Dark) { Shell(vm, s) }
        }
        compose.onNodeWithText(app.getString(R.string.hero_ready)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.nav_settings)).assertIsDisplayed()
        val f = File("build/outputs/ui-screens/home-tablet-landscape.png").apply { parentFile?.mkdirs() }
        compose.onRoot().captureRoboImage(f)
        assertTrue(f.length() > 1000)
    }
}
