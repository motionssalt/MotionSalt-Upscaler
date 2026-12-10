package com.motionsalt.upscaler

import androidx.test.core.app.ApplicationProvider
import com.motionsalt.core.LossKind
import com.motionsalt.core.Pairing
import com.motionsalt.core.Protocol
import com.motionsalt.core.VitalsStore
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.ui.diagnosticsText
import com.motionsalt.upscaler.ui.endedBody
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** One-second vitals reach the phone, are stored, survive a restart, and explain the loss when the session ends. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = MsuApp::class)
class VitalsFlowTest {
    private val asked = CopyOnWriteArrayList<String>()
    private val seq = AtomicInteger(0)

    private fun frame(n: Int) = """{"kind":"vitals","vseq":$n,"ts":1.0,"d":{"t":${1_700_000_000 + n},"up":$n,"busy":0,"ram":[1200,13000],"gpu":[0,15100],"disk":50.0,"load":0.2,"mem":"ok","cf":[1,0],"log":["system: tick $n"]}}"""

    @Test fun vitalsAreStoredPersistedAndExplainTheLoss() {
        val app = ApplicationProvider.getApplicationContext<MsuApp>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                val path = x.requestURI.path
                val query = x.requestURI.rawQuery.orEmpty()
                val (status, body) = when (path) {
                    "/api/v1/health" -> 200 to """{"session_id":"vit01","api_version":"1.0.0","min_app_version":"1.0.0","setup":{"state":"done"}}"""
                    "/api/v1/jobs" -> 200 to """{"jobs":[]}"""
                    "/api/v1/logs" -> {
                        asked += query
                        Thread.sleep(150)
                        val after = Regex("vafter=(\\d+)").find(query)?.groupValues?.get(1)?.toInt() ?: -1
                        val n = seq.incrementAndGet().coerceAtMost(40)
                        val vit = if (after < 0) "" else ((after + 1)..n).joinToString(",") { frame(it) }
                        200 to """{"events":[],"last_seq":0,"has_more":false,"session_id":"vit01","vitals":[$vit],"last_vseq":$n}"""
                    }
                    else -> 404 to "{}"
                }
                val bytes = body.toByteArray()
                x.sendResponseHeaders(status, bytes.size.toLong())
                x.responseBody.use { it.write(bytes) }
            }
            start()
        }
        val url = "http://127.0.0.1:${server.address.port}"
        fun waitFor(what: String, done: () -> Boolean) {
            val end = System.currentTimeMillis() + 60_000
            while (!done()) {
                if (System.currentTimeMillis() >= end) error("timed out: $what; asked=${asked.take(3)} phase=${SessionRepository.state.value.phase}")
                shadowOf(app.mainLooper).idleFor(java.time.Duration.ofMillis(50))
                Thread.sleep(20)
            }
        }
        try {
            SessionRepository.init(app)
            SessionRepository.allowInsecure = true
            SessionRepository.startService = false
            SessionRepository.pollMs = 100
            SessionRepository.connect(Protocol.encode(Pairing(url, "fixture-token", "vit01")))
            waitFor("connected") { SessionRepository.state.value.phase == Phase.Connected }
            waitFor("vitals stored") { SessionRepository.vitals.samples().size >= 5 }
            assertTrue("the poll fallback asks for vitals: $asked", asked.any { it.contains("vafter=") })
            val stored = SessionRepository.vitals.samples()
            assertEquals(stored.map { it.vseq }, stored.map { it.vseq }.distinct().sorted())  // no duplicates, in order
            // A new process reads the same buffer back from disk.
            // (the repository is a process-wide singleton, so read the directory it really uses)
            val again = VitalsStore(SessionRepository.vitals.dir).open("vit01")
            assertTrue("on disk ${again.samples().size}, in memory ${stored.size}", again.samples().size >= stored.size.coerceAtMost(5))

            server.stop(0)
            waitFor("ended") { SessionRepository.state.value.phase == Phase.Ended }
            val s = SessionRepository.state.value
            assertEquals(LossKind.HEALTHY_SILENT, s.loss!!.kind)
            assertTrue(endedBody(s, "generic").contains("stopped responding while it looked healthy"))
            val report = diagnosticsText(s)
            assertTrue(report, report.contains("Last 30 seconds") && report.contains("Verdict:"))
            assertFalse(report.contains("fixture-token") || report.contains("MSU1.") || report.contains("127.0.0.1"))
        } finally {
            SessionRepository.disconnect()
            SessionRepository.toConnect()
            SessionRepository.forgetSaved()
            SessionRepository.allowInsecure = false
            SessionRepository.startService = true
            SessionRepository.pollMs = 2200L
        }
    }

    @Test fun restoreWhenColabDiedShowsPersistedVitalsVerdict() {
        val app = ApplicationProvider.getApplicationContext<MsuApp>()
        fun waitFor(what: String, done: () -> Boolean) {
            val end = System.currentTimeMillis() + 15_000
            while (!done()) {
                if (System.currentTimeMillis() >= end) error("timed out: $what phase=${SessionRepository.state.value.phase}")
                shadowOf(app.mainLooper).idleFor(java.time.Duration.ofMillis(50))
                Thread.sleep(20)
            }
        }
        try {
            SessionRepository.init(app)
            SessionRepository.allowInsecure = true
            SessionRepository.startService = false
            val code = Protocol.encode(Pairing("http://127.0.0.1:1", "tok", "vitdead1"))
            val store = VitalsStore(SessionRepository.vitals.dir).open("vitdead1")
            store.append(com.motionsalt.core.VitalsSample.fromFrame(org.json.JSONObject(frame(1)), 1_700_000_000_000L)!!)
            store.close()
            SessionRepository.prefs.lastCode = code
            SessionRepository.prefs.sessionActive = true
            SessionRepository.toConnect()
            SessionRepository.restore()
            waitFor("ended on restore") { SessionRepository.state.value.phase == Phase.Ended }
            val s = SessionRepository.state.value
            assertEquals(LossKind.HEALTHY_SILENT, s.loss!!.kind)
            assertTrue(diagnosticsText(s).contains("Last 30 seconds"))
        } finally {
            SessionRepository.disconnect()
            SessionRepository.toConnect()
            SessionRepository.forgetSaved()
            SessionRepository.allowInsecure = false
            SessionRepository.startService = true
        }
    }
}
