package com.motionsalt.upscaler

import android.app.NotificationManager
import android.content.Intent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.motionsalt.core.AlertTarget
import com.motionsalt.core.Job
import com.motionsalt.core.NotifAction
import com.motionsalt.core.NotifChannel
import com.motionsalt.core.NotificationModel
import com.motionsalt.core.Pairing
import com.motionsalt.core.Protocol
import com.motionsalt.core.SessionSnapshot
import com.motionsalt.upscaler.colab.ColabHostManager
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.ui.ColabHostChromeAndBanners
import com.motionsalt.upscaler.ui.DisconnectedScreen
import com.motionsalt.upscaler.ui.StopEverythingSheet
import com.motionsalt.upscaler.ui.theme.MsTheme
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
class StopEverythingF5Test {
    @get:Rule val compose = createComposeRule()

    private fun app() = ApplicationProvider.getApplicationContext<MsuApp>()
    private var server: HttpServer? = null

    @After
    fun tearDown() {
        ColabHostManager.stopColabSession()
        ColabHostManager.removeAllAccounts()
        SessionRepository.disconnect()
        SessionRepository.toConnect()
        SessionRepository.allowInsecure = false
        SessionRepository.startService = true
        server?.stop(0)
        server = null
    }

    @Test
    fun notificationStopActionsOpenConfirmationTarget() {
        val app = app()
        val controller = Robolectric.buildService(SessionService::class.java).create()
        val service = controller.get()
        try {
            val acc = ColabHostManager.addAccount("Notif Acct", openSignInImmediately = false)
            ColabHostManager.openColab(acc)
            shadowOf(app.mainLooper).idle()
            service.onStartCommand(Intent(app, SessionService::class.java), 0, 1)
            val fg = checkNotNull(shadowOf(service).lastForegroundNotification)
            val stopAction = fg.actions?.firstOrNull { it.title.toString() == app.getString(R.string.colab_stop_short) }
            assertNotNull(stopAction)
            val saved = shadowOf(stopAction!!.actionIntent).savedIntent
            assertEquals(AlertTarget.ConfirmStop.encode(), saved.getStringExtra(SessionService.EXTRA_ALERT_TARGET))
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun browserStopButtonOpensConfirmationWithoutKillingSession() {
        val app = app()
        ColabHostManager.init(app)
        val acc = ColabHostManager.addAccount("Browser Acct", openSignInImmediately = false)
        ColabHostManager.openColab(acc)
        shadowOf(app.mainLooper).idle()
        assertFalse(SessionRepository.state.value.stopConfirmVisible)

        compose.setContent {
            MsTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    ColabHostChromeAndBanners(ColabHostManager.state.value)
                }
            }
        }
        compose.onNodeWithTag("colab_stop_btn").performClick()
        assertTrue(SessionRepository.state.value.stopConfirmVisible)
        // Session is still active until confirmed!
        assertTrue(ColabHostManager.state.value.isSessionActive)
    }

    @Test
    fun confirmationWarnsAboutRunningJobAndCancelKeepsSession() {
        var confirmed = 0
        var dismissed = 0
        val runningJob = Job.parse(JSONObject("""{"id":"j1","source_id":"s1","state":"running"}"""))
        compose.setContent {
            MsTheme {
                StopEverythingSheet(
                    s = SessionState(
                        phase = Phase.Connected,
                        pairing = Pairing("https://x.trycloudflare.com", "tok", "s1"),
                        jobs = listOf(runningJob),
                        stopConfirmVisible = true,
                    ),
                    onDismiss = { dismissed++ },
                    onConfirmStop = { confirmed++ },
                    onLeaveRunning = {},
                )
            }
        }
        compose.onNodeWithText(app().getString(R.string.disc_sheet_title)).assertIsDisplayed()
        compose.onNodeWithText(app().getString(R.string.stop_all_job_running)).assertIsDisplayed()
        compose.onNodeWithTag("cancel_stop_btn").performClick()
        assertEquals(1, dismissed)
        assertEquals(0, confirmed)
    }

    @Test
    fun stopEverythingSendsReleaseShutdownAndClearsEverything() {
        val shutdownCalls = AtomicInteger(0)
        val shutdownBody = AtomicReference("")
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).also { server = it }
        srv.createContext("/api/v1/") { ex ->
            val path = ex.requestURI.path
            val body = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val (code, resp) = when (path) {
                "/api/v1/health" -> 200 to """{"session_id":"st1","api_version":"1.0.0","min_app_version":"1.0.0","gpu":{"name":"Fake T4","mem_total_mb":15360},"setup":{"state":"done","percent":100},"engine":{"state":"ready"},"watchdog":"working","last_seq":0}"""
                "/api/v1/capabilities" -> 200 to """{"groups":[],"controls":[],"presets":[],"features":{"stop":true}}"""
                "/api/v1/setup/status" -> 200 to """{"state":"done","percent":100,"steps":[]}"""
                "/api/v1/jobs" -> 200 to """{"jobs":[]}"""
                "/api/v1/logs" -> 200 to """{"events":[],"last_seq":0,"has_more":false,"session_id":"st1"}"""
                "/api/v1/shutdown" -> {
                    shutdownCalls.incrementAndGet()
                    shutdownBody.set(body)
                    202 to """{"state":"stopping","jobs_cancelled":1,"release_runtime":true}"""
                }
                else -> 404 to "{}"
            }
            val out = resp.toByteArray()
            ex.sendResponseHeaders(code, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        srv.start()

        val appCtx = app()
        SessionRepository.init(appCtx)
        SessionRepository.startService = false
        SessionRepository.allowInsecure = true
        val acc = ColabHostManager.addAccount("Stop Acct", openSignInImmediately = false)
        ColabHostManager.openColab(acc)

        val pair = Pairing("http://127.0.0.1:${srv.address.port}", "tok", "st1")
        SessionRepository.connect(Protocol.encode(pair))
        waitUntil { SessionRepository.state.value.phase == Phase.Connected }
        assertTrue(SessionRepository.hasSaved)

        SessionRepository.requestStopConfirmation()
        assertTrue(SessionRepository.state.value.stopConfirmVisible)

        SessionRepository.stopEverything()
        waitUntil { SessionRepository.state.value.phase == Phase.Disconnected }

        assertEquals(1, shutdownCalls.get())
        assertTrue(JSONObject(shutdownBody.get()).optBoolean("release_runtime", false))
        assertFalse(SessionRepository.hasSaved)
        assertNull(SessionRepository.prefs.lastCode)
        assertFalse(SessionRepository.prefs.sessionActive)
        assertFalse(ColabHostManager.state.value.isSessionActive)
        assertFalse(ColabHostManager.state.value.isBrowserVisible)
        assertFalse(SessionRepository.state.value.stoppedWithUnreachableColab)
        val nm = appCtx.getSystemService(NotificationManager::class.java)
        assertTrue(nm.activeNotifications.isEmpty())
    }

    @Test
    fun stopEverythingCleansUpPhoneAndShowsGuidanceWhenBackendUnreachable() {
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).also { server = it }
        srv.createContext("/api/v1/") { ex ->
            val path = ex.requestURI.path
            val (code, resp) = when (path) {
                "/api/v1/health" -> 200 to """{"session_id":"st2","api_version":"1.0.0","min_app_version":"1.0.0","gpu":{"name":"Fake T4","mem_total_mb":15360},"setup":{"state":"done","percent":100},"engine":{"state":"ready"},"watchdog":"working","last_seq":0}"""
                "/api/v1/capabilities" -> 200 to """{"groups":[],"controls":[],"presets":[]}"""
                "/api/v1/setup/status" -> 200 to """{"state":"done","percent":100,"steps":[]}"""
                "/api/v1/jobs" -> 200 to """{"jobs":[]}"""
                "/api/v1/logs" -> 200 to """{"events":[],"last_seq":0,"has_more":false,"session_id":"st2"}"""
                else -> 502 to "{}"
            }
            val out = resp.toByteArray()
            ex.sendResponseHeaders(code, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        srv.start()

        val appCtx = app()
        SessionRepository.init(appCtx)
        SessionRepository.startService = false
        SessionRepository.allowInsecure = true
        val pair = Pairing("http://127.0.0.1:${srv.address.port}", "tok", "st2")
        SessionRepository.connect(Protocol.encode(pair))
        waitUntil { SessionRepository.state.value.phase == Phase.Connected }

        // Stop the mock server so /shutdown cannot reach Colab
        srv.stop(0)
        server = null

        SessionRepository.stopEverything()
        waitUntil { SessionRepository.state.value.phase == Phase.Disconnected }

        assertFalse(SessionRepository.hasSaved)
        assertTrue(SessionRepository.state.value.stoppedWithUnreachableColab)

        compose.setContent {
            MsTheme {
                DisconnectedScreen(
                    canReconnect = SessionRepository.hasSaved,
                    onPairNew = {},
                    onReconnect = {},
                    unreachableColab = SessionRepository.state.value.stoppedWithUnreachableColab,
                )
            }
        }
        compose.onNodeWithText(appCtx.getString(R.string.disc_title)).assertIsDisplayed()
        compose.onNodeWithText(appCtx.getString(R.string.disc_body_unreachable)).assertIsDisplayed()
        compose.onNodeWithText(appCtx.getString(R.string.open_colab)).assertIsDisplayed()
    }

    private fun waitUntil(timeoutMs: Long = 12_000L, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(app().mainLooper).idleFor(java.time.Duration.ofMillis(100))
            if (cond()) return
            Thread.sleep(20)
        }
        assertTrue("Condition timed out", cond())
    }
}
