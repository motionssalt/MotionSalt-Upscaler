package com.motionsalt.upscaler

import androidx.test.core.app.ApplicationProvider
import com.motionsalt.core.Pairing
import com.motionsalt.core.Protocol
import com.motionsalt.core.Verdict
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.ui.endedBody
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The app follows a new address given by a fake rendezvous Worker, and later shows its verdict. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = MsuApp::class)
class ReattachTest {
    private fun server(handler: (String) -> Pair<Int, String>) = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            val (status, body) = handler(x.requestURI.path)
            val bytes = body.toByteArray()
            x.sendResponseHeaders(status, bytes.size.toLong())
            x.responseBody.use { it.write(bytes) }
        }
        start()
    }
    private val HttpServer.url get() = "http://127.0.0.1:${address.port}"
    private fun backend() = server { path ->
        when (path) {
            "/api/v1/health" -> 200 to """{"session_id":"fake01","api_version":"1.0.0","min_app_version":"1.0.0","setup":{"state":"done"}}"""
            "/api/v1/jobs" -> 200 to """{"jobs":[]}"""
            else -> 404 to "{}"
        }
    }

    @Test fun switchesAddressThenShowsVerdict() {
        val app = ApplicationProvider.getApplicationContext<MsuApp>()
        val first = backend()
        val second = backend()
        val answer = AtomicReference(first.url to """{"busy":true}""")
        val worker = server { _ ->
            val (url, diag) = answer.get()
            200 to """{"url":"$url","server_time":1000000,"last_heartbeat_at":990000,"diag":$diag}"""
        }
        fun waitFor(what: String, done: () -> Boolean) {
            val end = System.currentTimeMillis() + 60_000
            while (!done()) {
                if (System.currentTimeMillis() >= end) {
                    val s = SessionRepository.state.value
                    java.io.File("build/outputs/ui-screens/reattach.log").apply { parentFile?.mkdirs() }
                        .writeText("reattach timed out: $what phase=${s.phase} issue=${s.issue} reachable=${s.reachable} failures=${s.failures}\n")
                    error("timed out: $what")
                }
                shadowOf(app.mainLooper).idleFor(java.time.Duration.ofMillis(50))
                Thread.sleep(20)
            }
        }
        try {
            SessionRepository.init(app)
            SessionRepository.allowInsecure = true
            SessionRepository.startService = false
            SessionRepository.pollMs = 100
            SessionRepository.rendezvousEveryMs = 100
            SessionRepository.connect(Protocol.encode(Pairing(first.url, "fixture", "fake01", worker.url)))
            waitFor("connected") { SessionRepository.state.value.phase == Phase.Connected }
            answer.set(second.url to """{"busy":true}""")
            first.stop(0)
            waitFor("re-attached") { SessionRepository.state.value.let { it.pairing?.url == second.url && it.reachable } }
            assertEquals(second.url, Protocol.parse(SessionRepository.prefs.lastCode!!).url)
            answer.set(second.url to """{"final":true,"reason":"crash","oom":true,"job":{"stage":"Pass 1 of 1","pct":40}}""")
            second.stop(0)
            waitFor("ended") { SessionRepository.state.value.phase == Phase.Ended }
            val s = SessionRepository.state.value
            assertEquals(Verdict.OUT_OF_MEMORY, s.verdict)
            val text = endedBody(s, "generic")
            assertTrue(text, text.contains("ran out of memory") && text.contains("40% done"))
        } finally {
            SessionRepository.disconnect()
            SessionRepository.toConnect()
            SessionRepository.forgetSaved()
            SessionRepository.allowInsecure = false
            SessionRepository.startService = true
            SessionRepository.pollMs = 2200L
            SessionRepository.rendezvousEveryMs = 10_000L
            worker.stop(0)
        }
    }
}
