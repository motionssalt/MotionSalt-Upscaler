package com.motionsalt.upscaler.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.motionsalt.core.Health
import com.motionsalt.upscaler.MsuApp
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.ui.theme.MsTheme
import com.motionsalt.upscaler.ui.theme.NavStyle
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

    private fun readyState() = SessionState(
        phase = Phase.Connected,
        health = Health.parse(JSONObject("""{"session_id":"s1","gpu":{"name":"Tesla T4","mem_total_mb":15360,"mem_used_mb":2048,"util":12},"setup":{"state":"done","percent":100},"engine":{"state":"ready","mode":"tensorrt"},"disk_free_gb":55.0,"watchdog":"idle"}""")),
        jobs = emptyList(),
        reachable = true,
    )

    @Test fun landscapeTabletUsesNavigationRail() {
        val app = ApplicationProvider.getApplicationContext<MsuApp>()
        val vm = AppViewModel(app, SavedStateHandle()).apply { selectNavStyle(NavStyle.Docked) }
        compose.setContent {
            MsTheme(ThemeChoice.Dark) { Shell(vm, readyState()) }
        }
        compose.onNodeWithText(app.getString(R.string.hero_ready)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.nav_settings)).assertIsDisplayed()
        val f = File("build/outputs/ui-screens/home-tablet-landscape.png").apply { parentFile?.mkdirs() }
        compose.onRoot().captureRoboImage(f)
        assertTrue(f.length() > 1000)
    }

    @Test fun landscapeTabletUsesFloatingNavigationRail() {
        val app = ApplicationProvider.getApplicationContext<MsuApp>()
        val vm = AppViewModel(app, SavedStateHandle()).apply { selectNavStyle(NavStyle.Floating) }
        compose.setContent {
            MsTheme(ThemeChoice.Dark) { Shell(vm, readyState()) }
        }
        compose.onNodeWithTag("floating_nav_rail").assertIsDisplayed()
        compose.onNodeWithTag("nav_tab_${Dest.Settings.name}").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("nav_tab_${Dest.Settings.name}").assertIsSelected()
        compose.onNodeWithText(app.getString(R.string.set_appearance)).assertIsDisplayed()
        assertTrue("expected Settings dest", vm.dest == Dest.Settings)
        val f = File("build/outputs/ui-screens/home-tablet-floating-landscape.png").apply { parentFile?.mkdirs() }
        compose.onRoot().captureRoboImage(f)
        assertTrue(f.length() > 1000)
    }
}
