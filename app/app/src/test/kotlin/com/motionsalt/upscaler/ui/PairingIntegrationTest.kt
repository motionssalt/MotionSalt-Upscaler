package com.motionsalt.upscaler.ui

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.motionsalt.upscaler.MsuApp
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.SessionService
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionRepository
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** End-to-end pairing, setup failure/retry, disconnect, deep-link reconnect, and session-ended recovery against a loopback server. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = MsuApp::class)
class PairingIntegrationTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun pairsByCodeAndDeepLinkRunsSetupAndRecoversFromLoss() {
        val setup = AtomicReference("idle")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path.removePrefix("/api/v1")
            val phase = setup.get()
            val (status, body) = if (exchange.requestHeaders.getFirst("Authorization") != "Bearer fixture") {
                401 to "{}"
            } else when (path) {
                "/health" -> if (phase == "dead") 503 to "{}" else 200 to """{"session_id":"fake","api_version":"1.0.0","min_app_version":"1.0.0","gpu":{"name":"Fake T4","mem_total_mb":15360},"setup":{"state":"$phase","percent":28},"watchdog":"${if (phase == "running") "quiet" else "idle"}"}"""
                "/setup/status" -> 200 to """{"state":"$phase","percent":28,"steps":[{"id":"deps","title":"Install dependencies","state":"$phase","percent":28}]}"""
                "/setup/start" -> { setup.set("running"); 200 to "{}" }
                "/setup/retry" -> { setup.set("done"); 200 to "{}" }
                "/capabilities" -> 200 to """{"features":{"pause":false}}"""
                "/jobs" -> 200 to """{"jobs":[]}"""
                else -> 404 to "{}"
            }
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val app = ApplicationProvider.getApplicationContext<MsuApp>()
        val contexts = shadowOf(app)
        val vm = AppViewModel(app, SavedStateHandle())
        fun label(id: Int) = app.getString(id)
        fun node(id: Int) = compose.onNodeWithText(label(id))
        val steps = File("build/outputs/ui-screens/steps.log").also { it.parentFile?.mkdirs(); it.writeText("") }
        fun step(text: String) { steps.appendText("${System.currentTimeMillis() % 1_000_000} $text\n") }

        // Infinite animations (wavy progress, shimmer) never go idle, so drive the clock by hand.
        compose.mainClock.autoAdvance = false
        compose.setContent { AppRoot(vm) {} }

        fun waitFor(id: Int) {
            step("waitFor ${label(id)}")
            val end = System.currentTimeMillis() + 20_000
            while (compose.onAllNodesWithText(label(id)).fetchSemanticsNodes().isEmpty()) {
                if (System.currentTimeMillis() >= end) {
                    val s = SessionRepository.state.value
                    step("TIMEOUT server=${setup.get()} phase=${s.phase} reachable=${s.reachable} health=${s.health?.setupState} setup=${s.setup?.state}")
                    error("Timed out waiting for '${label(id)}'")
                }
                shadowOf(app.mainLooper).idleFor(java.time.Duration.ofMillis(100)) // let delayed polls run
                compose.mainClock.advanceTimeBy(100)
                Thread.sleep(20)
            }
            step("found ${label(id)}")
        }
        fun shot(name: String) {
            step("shot $name")
            val target = File("build/outputs/ui-screens/$name.png")
            target.parentFile?.mkdirs()
            compose.onRoot().captureRoboImage(target)
            check(target.length() > 1000)
        }
        val pair = """{"v":1,"url":"http://127.0.0.1:${server.address.port}","token":"fixture","id":"fake"}"""
        val code = "MSU1." + Base64.getUrlEncoder().withoutPadding().encodeToString(pair.toByteArray())
        try {
            SessionRepository.allowInsecure = true
            SessionRepository.pollMs = 250
            shot("onboarding-entry")
            node(R.string.onb_skip).performClick()
            waitFor(R.string.go_to_colab)
            shot("connect-entry")
            step("input code")
            compose.mainClock.advanceTimeBy(300)
            compose.onAllNodes(hasSetTextAction()).onFirst().performScrollTo().performTextInput(code)
            compose.onAllNodes(hasText(label(R.string.connect)) and hasClickAction()).onFirst().performScrollTo().performClick()
            waitFor(R.string.finish_setup)
            check(contexts.nextStartedService?.component?.className == SessionService::class.java.name)
            shot("home-paired")
            node(R.string.finish_setup).performClick()
            waitFor(R.string.setup_start)
            compose.mainClock.advanceTimeBy(350)
            shadowOf(app.mainLooper).idle()
            node(R.string.setup_start).performScrollTo().performClick()
            compose.mainClock.advanceTimeBy(100)
            shadowOf(app.mainLooper).idle()
            waitFor(R.string.setup_hero_running)
            shot("setup-quiet")
            setup.set("failed"); SessionRepository.kick()
            waitFor(R.string.setup_hero_failed)
            shot("setup-failed")
            compose.mainClock.advanceTimeBy(350)
            shadowOf(app.mainLooper).idle()
            node(R.string.setup_retry_step).performScrollTo().performClick()
            compose.mainClock.advanceTimeBy(100)
            shadowOf(app.mainLooper).idle()
            waitFor(R.string.setup_hero_done)
            shot("setup-done")
            compose.runOnIdle { SessionRepository.disconnect() }
            waitFor(R.string.disc_title)
            check(contexts.nextStoppedService?.component?.className == SessionService::class.java.name)
            shot("disconnected")
            // Deliver the deep link (MainActivityIntentTest tests Activity onCreate/onNewIntent directly).
            compose.runOnIdle {
                vm.reset()
                SessionRepository.connect("motionsalt-upscaler://connect?code=$code", deepLink = true)
            }
            waitFor(R.string.hero_ready)
            setup.set("dead"); SessionRepository.kick()
            waitFor(R.string.ended_title)
            shot("session-ended")
            node(R.string.pair_new).performClick()
            waitFor(R.string.go_to_colab)
            check(SessionRepository.state.value.phase == Phase.None)
        } finally {
            step("finally cleanup")
            compose.runOnIdle {
                SessionRepository.disconnect()
                SessionRepository.toConnect()
                SessionRepository.allowInsecure = false
                SessionRepository.pollMs = 2200L
            }
            compose.mainClock.advanceTimeBy(100)
            compose.mainClock.autoAdvance = true
            server.stop(0)
        }
    }
}
