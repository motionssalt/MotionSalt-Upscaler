package com.motionsalt.upscaler.ui

import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.github.takahirom.roborazzi.captureRoboImage
import com.motionsalt.upscaler.MainActivity
import com.motionsalt.upscaler.MsuApp
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.SessionService
import com.motionsalt.upscaler.data.SessionRepository
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = MsuApp::class)
class PairingIntegrationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun pairsByCodeAndDeepLinkRunsSetupAndRecoversFromLoss() {
        val setup = AtomicReference("idle")
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/") { exchange ->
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
        val app = compose.activity.application
        val contexts = shadowOf(app)
        fun label(id: Int) = compose.activity.getString(id)
        fun node(id: Int) = compose.onNodeWithText(label(id))
        val steps = File("build/outputs/ui-screens/steps.log").also { it.parentFile?.mkdirs(); it.writeText("") }
        val lastStep = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
        val testThread = Thread.currentThread()
        fun step(text: String) { lastStep.set(System.currentTimeMillis()); steps.appendText("${System.currentTimeMillis() % 1_000_000} $text\n") }
        Thread {
            var dumped = false
            while (!dumped) {
                Thread.sleep(5_000)
                if (System.currentTimeMillis() - lastStep.get() > 30_000) {
                    dumped = true
                    steps.appendText("WATCHDOG no progress for 30s; test thread stack:\n" + testThread.stackTrace.take(40).joinToString("\n") { "  at $it" } + "\n")
                    Thread.getAllStackTraces().filterKeys { it.name.contains("main", true) || it.name.contains("Compose", true) }.forEach { (t, st) ->
                        steps.appendText("THREAD ${t.name}\n" + st.take(25).joinToString("\n") { "  at $it" } + "\n")
                    }
                }
            }
        }.apply { isDaemon = true }.start()
        // Infinite animations (wavy progress, shimmer) never go idle, so drive the clock by hand.
        compose.mainClock.autoAdvance = false
        fun waitFor(id: Int) {
            step("waitFor ${label(id)}")
            val end = System.currentTimeMillis() + 20_000
            while (compose.onAllNodesWithText(label(id)).fetchSemanticsNodes().isEmpty()) {
                check(System.currentTimeMillis() < end) { "Timed out waiting for '${label(id)}'" }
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
            step("input code"); compose.mainClock.advanceTimeBy(300); compose.onAllNodes(hasSetTextAction()).onFirst().performScrollTo().performTextInput(code)
            compose.onAllNodes(hasText(label(R.string.connect)) and hasClickAction()).onFirst().performScrollTo().performClick()
            waitFor(R.string.finish_setup)
            check(contexts.nextStartedService?.component?.className == SessionService::class.java.name)
            shot("home-paired")
            node(R.string.finish_setup).performClick()
            waitFor(R.string.setup_start)
            node(R.string.setup_start).performScrollTo().performClick()
            waitFor(R.string.setup_hero_running)
            shot("setup-quiet")
            setup.set("failed"); SessionRepository.kick()
            waitFor(R.string.setup_hero_failed)
            shot("setup-failed")
            node(R.string.setup_retry_step).performScrollTo().performClick()
            waitFor(R.string.setup_hero_done)
            shot("setup-done")
            compose.runOnIdle {
                // Robolectric does not implement SystemUI swipes; simulate removal and deliver
                // the exact service intent bound as the notification's delete action.
                val controller = Robolectric.buildService(SessionService::class.java).create()
                val service = controller.get()
                val notifications = app.getSystemService(NotificationManager::class.java)
                try {
                    service.onStartCommand(Intent(app, SessionService::class.java), 0, 1)
                    val tile = checkNotNull(shadowOf(service).lastForegroundNotification)
                    val dismiss = shadowOf(checkNotNull(tile.deleteIntent)).savedIntent
                    check(dismiss.action == SessionService.ACTION_REPOST)
                    notifications.cancel(SessionService.ID)
                    check(service.onStartCommand(dismiss, 0, 2) == Service.START_STICKY)
                    check(notifications.activeNotifications.any { it.id == SessionService.ID })
                    SessionRepository.disconnect()
                    notifications.cancel(SessionService.ID)
                    check(service.onStartCommand(dismiss, 0, 3) == Service.START_NOT_STICKY)
                    check(notifications.activeNotifications.none { it.id == SessionService.ID })
                } finally {
                    controller.destroy()
                }
            }
            waitFor(R.string.disc_title)
            check(contexts.nextStoppedService?.component?.className == SessionService::class.java.name)
            shot("disconnected")
            // Deliver the same singleTop intent Android dispatches from the Colab card.
            val request = Intent(Intent.ACTION_VIEW, Uri.parse("motionsalt-upscaler://connect?code=$code"), app, MainActivity::class.java)
            compose.runOnIdle {
                val method = MainActivity::class.java.getDeclaredMethod("onNewIntent", Intent::class.java)
                method.isAccessible = true
                method.invoke(compose.activity, request)
            }
            waitFor(R.string.hero_ready)
            setup.set("dead"); SessionRepository.kick()
            waitFor(R.string.ended_title)
            shot("session-ended")
            node(R.string.pair_new).performClick()
            waitFor(R.string.go_to_colab)
        } finally {
            step("finally cleanup")
            try {
                compose.runOnIdle {
                    SessionRepository.disconnect()
                    SessionRepository.toConnect()
                    SessionRepository.allowInsecure = false
                    SessionRepository.pollMs = 2200L
                }
                compose.mainClock.advanceTimeBy(100)
            } finally {
                compose.mainClock.autoAdvance = true
                server.stop(0)
            }
        }
    }
}
