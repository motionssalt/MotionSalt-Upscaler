package com.motionsalt.upscaler.ui

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.motionsalt.core.Job
import com.motionsalt.upscaler.ui.theme.MsTheme
import com.motionsalt.upscaler.ui.theme.ThemeChoice
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = android.app.Application::class)
class CreditsAndSpeedTest {
    @get:Rule val compose = createComposeRule()

    @Test fun creditsShowTheNameAndTheThreeLinks() {
        compose.setContent { MsTheme(ThemeChoice.Dark) { CreditsScreen {} } }
        compose.onNodeWithText("created by KZM.FX", substring = true).assertExists()
        listOf("https://t.me/kzm_fx_upscaler", "https://www.tiktok.com/@kzm.fx", "https://guns.lol/kzm.fx").forEach {
            compose.onNodeWithText(it).assertExists()
            compose.onNodeWithTag("credit_$it").assertHasClickAction()
        }
    }

    @Test fun jobSpeedIsParsedAndOptional() {
        assertNull(Job.parse(JSONObject("""{"id":"a"}""")).speed)
        val speed = Job.parse(JSONObject("""{"id":"a","speed":{"fps":3.5,"frames":200,"bottleneck_label":"model",
            "stages":{"inference":{"ms":210.4},"blend":{"ms":0.0}},"engine":{"backend":"TensorRT","precision":"fp16","scale":2,"cuda_graph":true}}}""")).speed!!
        assertEquals("model 210.4 ms", speed.stageLine)
        assertEquals("TensorRT fp16 2x CUDA graph", speed.engine)
        compose.setContent { MsTheme(ThemeChoice.Dark) { SpeedCard(speed) } }
        compose.onNodeWithText("3.50 fps over 200 frames").assertExists()
    }
}
