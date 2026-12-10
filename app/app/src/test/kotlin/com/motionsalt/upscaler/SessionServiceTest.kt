package com.motionsalt.upscaler

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.motionsalt.core.AlertTarget
import com.motionsalt.core.Health
import com.motionsalt.core.Job
import com.motionsalt.core.LossKind
import com.motionsalt.core.LossVerdict
import com.motionsalt.core.NotifChannel
import com.motionsalt.core.Pairing
import com.motionsalt.upscaler.colab.ColabHostManager
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.data.SessionState
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = MsuApp::class)
class SessionServiceTest {
    @Test
    fun android14SwipeRepostsOnlyWhileSessionIsLive() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            val path = exchange.requestURI.path.removePrefix("/api/v1")
            val body = when (path) {
                "/health" -> """{"session_id":"svc","api_version":"1.0.0","min_app_version":"1.0.0","gpu":{"name":"Fake T4","mem_total_mb":15360},"setup":{"state":"done","percent":100},"watchdog":"idle"}"""
                "/jobs" -> """{"jobs":[]}"""
                "/capabilities" -> """{"features":{"pause":false}}"""
                else -> "{}"
            }
            val bytes = body.toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        val app = ApplicationProvider.getApplicationContext<MsuApp>()
        val pair = """{"v":1,"url":"http://127.0.0.1:${server.address.port}","token":"t","id":"svc"}"""
        val code = "MSU1." + Base64.getUrlEncoder().withoutPadding().encodeToString(pair.toByteArray())
        val controller = Robolectric.buildService(SessionService::class.java).create()
        val service = controller.get()
        val notifications = app.getSystemService(NotificationManager::class.java)
        try {
            SessionRepository.allowInsecure = true
            SessionRepository.startService = false
            SessionRepository.connect(code)
            val deadline = System.currentTimeMillis() + 5_000
            while (SessionRepository.state.value.phase != Phase.Connected && System.currentTimeMillis() < deadline) {
                Thread.sleep(25)
                shadowOf(app.mainLooper).idle()
            }
            assertEquals(Phase.Connected, SessionRepository.state.value.phase)
            service.onStartCommand(Intent(app, SessionService::class.java), 0, 1)
            val tile = checkNotNull(shadowOf(service).lastForegroundNotification)
            val dismiss = shadowOf(checkNotNull(tile.deleteIntent)).savedIntent
            assertEquals(SessionService.ACTION_REPOST, dismiss.action)
            notifications.cancel(SessionService.ID)
            assertEquals(Service.START_STICKY, service.onStartCommand(dismiss, 0, 2))
            assertTrue(notifications.activeNotifications.any { it.id == SessionService.ID })

            SessionRepository.disconnect()
            notifications.cancel(SessionService.ID)
            assertEquals(Service.START_NOT_STICKY, service.onStartCommand(dismiss, 0, 3))
            assertTrue(notifications.activeNotifications.none { it.id == SessionService.ID })
        } finally {
            SessionRepository.disconnect()
            SessionRepository.toConnect()
            SessionRepository.allowInsecure = false
            SessionRepository.startService = true
            controller.destroy()
            server.stop(0)
        }
    }

    private fun health(setup: String) = Health("al1", null, setup, 100, null, "ready", null, null, null, 0, null, "idle", 1L)
    private fun job(id: String, state: String, name: String = "anime_4k.mp4", err: String? = null) = Job.parse(JSONObject(
        """{"id":"$id","source_id":"s1","state":"$state","error":${if (err != null) """{"code":"e","message":"$err"}""" else "null"},
          "output":${if (state == "completed") """{"filename":"$name","size_bytes":100,"kind":"video","mime":"video/mp4"}""" else "null"}}"""
    ))

    @Test
    fun alertChannelIsHighImportanceAndEventsNotifyOnceWithDeepLinks() {
        val app = ApplicationProvider.getApplicationContext<MsuApp>()
        SessionRepository.init(app)
        SessionRepository.prefs.notifyLedger = null
        val controller = Robolectric.buildService(SessionService::class.java).create()
        val service = controller.get()
        val nm = app.getSystemService(NotificationManager::class.java)
        try {
            val alertCh = checkNotNull(nm.getNotificationChannel(NotifChannel.Alert.id))
            val progCh = checkNotNull(nm.getNotificationChannel(NotifChannel.Progress.id))
            assertEquals(NotificationManager.IMPORTANCE_HIGH, alertCh.importance)
            assertEquals(NotificationManager.IMPORTANCE_LOW, progCh.importance)
            assertTrue(alertCh.shouldVibrate())

            val p = Pairing("https://x.trycloudflare.com", "tok", "al1")
            val jDone = "0123456789abcdef"
            val jFail = "fedcba9876543210"

            // Setup running -> done
            service.processAlerts(SessionState(phase = Phase.Connected, pairing = p, health = health("running"), jobs = emptyList()), nowMs = 1_000)
            service.processAlerts(SessionState(phase = Phase.Connected, pairing = p, health = health("done"), jobs = emptyList()), nowMs = 2_000)
            val setupId = SessionService.alertNotifId("setup:al1")
            val setupNotif = nm.activeNotifications.firstOrNull { it.id == setupId }?.notification
            assertNotNull(setupNotif)
            assertEquals(NotifChannel.Alert.id, setupNotif!!.channelId)
            assertEquals("Setup complete. Ready to upscale.", setupNotif.extras.getString(Notification.EXTRA_TEXT))
            assertEquals(AlertTarget.Setup.encode(), shadowOf(setupNotif.contentIntent).savedIntent.getStringExtra(SessionService.EXTRA_ALERT_TARGET))

            // Replay setup running->done must NOT repost after cancel
            nm.cancel(setupId)
            service.processAlerts(SessionState(phase = Phase.Connected, pairing = p, health = health("running"), jobs = emptyList()), nowMs = 3_000)
            service.processAlerts(SessionState(phase = Phase.Connected, pairing = p, health = health("done"), jobs = emptyList()), nowMs = 4_000)
            assertTrue(nm.activeNotifications.none { it.id == setupId })

            // Job running -> completed (includes output name, Result target, and Download action)
            service.processAlerts(SessionState(phase = Phase.Connected, pairing = p, health = health("done"), jobs = listOf(job(jDone, "running"))), nowMs = 5_000)
            service.processAlerts(SessionState(phase = Phase.Connected, pairing = p, health = health("done"), jobs = listOf(job(jDone, "completed", "clip_4k.mp4"))), nowMs = 6_000)
            val doneId = SessionService.alertNotifId("job:$jDone:completed")
            val doneNotif = nm.activeNotifications.firstOrNull { it.id == doneId }?.notification
            assertNotNull(doneNotif)
            assertTrue(doneNotif!!.extras.getString(Notification.EXTRA_TEXT).orEmpty().contains("clip_4k.mp4"))
            assertEquals(AlertTarget.Result(jDone).encode(), shadowOf(doneNotif.contentIntent).savedIntent.getStringExtra(SessionService.EXTRA_ALERT_TARGET))
            val dlAction = doneNotif.actions?.firstOrNull { it.title.toString() == app.getString(R.string.action_download) }
            assertNotNull(dlAction)
            assertEquals(jDone, shadowOf(dlAction!!.actionIntent).savedIntent.getStringExtra("job"))

            // Job running -> failed (short reason, Log target)
            service.processAlerts(SessionState(phase = Phase.Connected, pairing = p, health = health("done"), jobs = listOf(job(jFail, "running"))), nowMs = 7_000)
            service.processAlerts(SessionState(phase = Phase.Connected, pairing = p, health = health("done"), jobs = listOf(job(jFail, "failed", err = "Out of VRAM"))), nowMs = 8_000)
            val failId = SessionService.alertNotifId("job:$jFail:failed")
            val failNotif = nm.activeNotifications.firstOrNull { it.id == failId }?.notification
            assertNotNull(failNotif)
            assertEquals("Out of VRAM", failNotif!!.extras.getString(Notification.EXTRA_TEXT))
            assertEquals(AlertTarget.Log(jFail).encode(), shadowOf(failNotif.contentIntent).savedIntent.getStringExtra(SessionService.EXTRA_ALERT_TARGET))

            // Outage >= 20s -> recovered
            service.processAlerts(SessionState(phase = Phase.Connected, pairing = p, reachable = false, failures = 3, health = health("done"), jobs = emptyList()), nowMs = 10_000)
            service.processAlerts(SessionState(phase = Phase.Connected, pairing = p, reachable = true, failures = 0, health = health("done"), jobs = emptyList()), nowMs = 40_000)
            val recId = SessionService.alertNotifId("recovered:al1:10")
            assertTrue(nm.activeNotifications.any { it.id == recId })

            // Session lost -> verdict text & Ended target
            val loss = LossVerdict(LossKind.OUT_OF_MEMORY, "Colab probably ran out of memory.", 40_000L)
            service.processAlerts(SessionState(phase = Phase.Ended, pairing = p, loss = loss), nowMs = 50_000)
            val lostId = SessionService.alertNotifId("lost:al1")
            val lostNotif = nm.activeNotifications.firstOrNull { it.id == lostId }?.notification
            assertNotNull(lostNotif)
            assertEquals("Colab probably ran out of memory.", lostNotif!!.extras.getString(Notification.EXTRA_TEXT))
            assertEquals(AlertTarget.Ended.encode(), shadowOf(lostNotif.contentIntent).savedIntent.getStringExtra(SessionService.EXTRA_ALERT_TARGET))
        } finally {
            nm.cancelAll()
            SessionRepository.prefs.notifyLedger = null
            controller.destroy()
        }
    }

    @Test
    fun foregroundServiceStaysAliveForColabHostAndStopsOnStopColabAction() {
        val app = ApplicationProvider.getApplicationContext<MsuApp>()
        ColabHostManager.init(app)
        val controller = Robolectric.buildService(SessionService::class.java).create()
        val service = controller.get()
        try {
            val acc = ColabHostManager.addAccount("KeepAlive Acct", openSignInImmediately = false)
            ColabHostManager.openColab(acc)
            shadowOf(app.mainLooper).idle()
            assertEquals(Service.START_STICKY, service.onStartCommand(Intent(app, SessionService::class.java), 0, 1))
            val fg = checkNotNull(shadowOf(service).lastForegroundNotification)
            assertEquals("Colab session active (KeepAlive Acct)", fg.extras.getString(Notification.EXTRA_TITLE))

            val stopIntent = Intent(app, SessionService::class.java).setAction(SessionService.ACTION_STOP_COLAB)
            assertEquals(Service.START_NOT_STICKY, service.onStartCommand(stopIntent, 0, 2))
            assertFalse(ColabHostManager.state.value.isSessionActive)
            assertFalse(ColabHostManager.isWakeLockHeld)
            assertFalse(ColabHostManager.isWifiLockHeld)
        } finally {
            ColabHostManager.stopColabSession()
            ColabHostManager.removeAllAccounts()
            controller.destroy()
        }
    }
}
