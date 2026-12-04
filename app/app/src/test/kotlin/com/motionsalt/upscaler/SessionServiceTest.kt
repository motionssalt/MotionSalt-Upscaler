package com.motionsalt.upscaler

import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionRepository
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.Base64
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
}
