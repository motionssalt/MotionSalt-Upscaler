package com.motionsalt.upscaler

import android.os.SystemClock
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

data class WsPingRecord(
    val arrivalElapsedMs: Long,
    val seq: Int,
    val visibilityState: String,
    val hidden: Boolean,
)

/**
 * Local loopback HTTP + RFC 6455 WebSocket server for Android emulator instrumented tests.
 * Serves isolated profile-check pages, a fake Colab notebook page (with optional MSU1 card),
 * mock backend API endpoints for auto-pairing, and records live 1-second WebSocket pings.
 */
class FakeColabTestServer {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val running = AtomicBoolean(true)
    private val pool = Executors.newCachedThreadPool()
    private val pingRecords = Collections.synchronizedList(mutableListOf<WsPingRecord>())

    @Volatile
    var pairingCodeToServe: String = ""

    val port: Int get() = socket.localPort
    val baseOrigin: String get() = "http://127.0.0.1:$port"

    fun start() {
        pool.submit {
            while (running.get()) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                pool.submit { handleClient(client) }
            }
        }
    }

    fun pingsSnapshot(): List<WsPingRecord> = synchronized(pingRecords) { pingRecords.toList() }

    fun clearPings() = synchronized(pingRecords) { pingRecords.clear() }

    fun stop() {
        running.set(false)
        runCatching { socket.close() }
        pool.shutdownNow()
    }

    private fun handleClient(client: Socket) {
        client.use { s ->
            s.soTimeout = 30_000
            val inp = BufferedInputStream(s.getInputStream())
            val out = s.getOutputStream()
            val req = readHeaders(inp) ?: return
            val pathWithQuery = req.target
            val path = pathWithQuery.substringBefore('?')
            val query = pathWithQuery.substringAfter('?', "")
            val upgrade = req.headers["upgrade"]?.lowercase()
            if (upgrade == "websocket" && path == "/ws") {
                handleWebSocket(s, inp, out, req.headers["sec-websocket-key"].orEmpty())
                return
            }

            val (status, contentType, bodyBytes) = when {
                path == "/profile-test" -> {
                    val setVal = parseQueryParam(query, "set")
                    val html = profileTestHtml(setVal)
                    Triple(200, "text/html; charset=utf-8", html.toByteArray(StandardCharsets.UTF_8))
                }
                path == "/pick" -> Triple(200, "text/html; charset=utf-8", """
                    <meta name=viewport content="width=device-width,initial-scale=1">
                    <button onclick="document.querySelector('#m').click()">Select several</button>
                    <input id=m type=file multiple hidden onchange="window.filesPicked=Array.from(this.files,f=>f.name).sort().join('|')">
                    <button onclick="document.querySelector('#v').click()">Select video</button>
                    <input id=v type=file accept="video/*" hidden onchange="window.videoSize=this.files[0].size">
                """.trimIndent().toByteArray(StandardCharsets.UTF_8))
                path == "/colab" -> {
                    val withCard = parseQueryParam(query, "card") == "1"
                    val html = fakeColabHtml(withCard, pairingCodeToServe)
                    Triple(200, "text/html; charset=utf-8", html.toByteArray(StandardCharsets.UTF_8))
                }
                path == "/api/v1/health" -> Triple(
                    200,
                    "application/json",
                    """{"session_id":"emu1","api_version":"1.0.0","min_app_version":"1.0.0","gpu":{"available":true,"name":"Tesla T4","mem_total_mb":15360,"mem_used_mb":100,"util":2,"temp_c":40},"setup":{"state":"idle","percent":0},"engine":{"state":"ready"},"watchdog":"idle","last_seq":1}"""
                        .toByteArray(StandardCharsets.UTF_8),
                )
                path == "/api/v1/capabilities" -> Triple(
                    200,
                    "application/json",
                    """{"groups":[],"controls":[],"presets":[],"features":{"pause":false}}""".toByteArray(StandardCharsets.UTF_8),
                )
                path == "/api/v1/jobs" -> Triple(
                    200,
                    "application/json",
                    """{"jobs":[]}""".toByteArray(StandardCharsets.UTF_8),
                )
                path.startsWith("/api/v1/logs") -> Triple(
                    200,
                    "application/json",
                    """{"events":[],"lines":[],"next_seq":1}""".toByteArray(StandardCharsets.UTF_8),
                )
                else -> Triple(200, "application/json", "{}".toByteArray(StandardCharsets.UTF_8))
            }
            val header = buildString {
                append("HTTP/1.1 $status OK\r\n")
                append("Content-Type: $contentType\r\n")
                append("Content-Length: ${bodyBytes.size}\r\n")
                append("Cache-Control: no-store\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(header.toByteArray(StandardCharsets.US_ASCII))
            out.write(bodyBytes)
            out.flush()
        }
    }

    private fun handleWebSocket(socket: Socket, inp: InputStream, out: OutputStream, key: String) {
        socket.soTimeout = 0
        val digest = MessageDigest.getInstance("SHA-1")
            .digest((key.trim() + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(StandardCharsets.US_ASCII))
        val accept = Base64.getEncoder().encodeToString(digest)
        val hs = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n"
        out.write(hs.toByteArray(StandardCharsets.US_ASCII))
        out.flush()

        while (running.get()) {
            val b0 = inp.read()
            if (b0 == -1) break
            val b1 = inp.read()
            if (b1 == -1) break
            val opcode = b0 and 0x0F
            val masked = (b1 and 0x80) != 0
            var len = (b1 and 0x7F).toLong()
            if (len == 126L) {
                len = (((inp.read() and 0xFF) shl 8) or (inp.read() and 0xFF)).toLong()
            } else if (len == 127L) {
                var v = 0L
                repeat(8) { v = (v shl 8) or (inp.read().toLong() and 0xFFL) }
                len = v
            }
            val maskKey = if (masked) ByteArray(4).also { readFully(inp, it) } else null
            val payload = ByteArray(len.toInt())
            readFully(inp, payload)
            if (maskKey != null) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
                }
            }
            when (opcode) {
                0x8 -> {
                    out.write(byteArrayOf(0x88.toByte(), 0x00))
                    out.flush()
                    break
                }
                0x9 -> {
                    val pongHeader = byteArrayOf(0x8A.toByte(), payload.size.toByte())
                    out.write(pongHeader)
                    out.write(payload)
                    out.flush()
                }
                0x1 -> {
                    val txt = String(payload, StandardCharsets.UTF_8)
                    runCatching {
                        val obj = JSONObject(txt)
                        pingRecords.add(
                            WsPingRecord(
                                arrivalElapsedMs = SystemClock.elapsedRealtime(),
                                seq = obj.optInt("seq", -1),
                                visibilityState = obj.optString("vis", "unknown"),
                                hidden = obj.optBoolean("hidden", false),
                            ),
                        )
                    }
                }
            }
        }
    }

    private fun readFully(inp: InputStream, buf: ByteArray) {
        var off = 0
        while (off < buf.size) {
            val n = inp.read(buf, off, buf.size - off)
            if (n < 0) throw EOFException()
            off += n
        }
    }

    private data class HttpReq(val target: String, val headers: Map<String, String>)

    private fun readHeaders(inp: InputStream): HttpReq? {
        val baos = ByteArrayOutputStream()
        var emptyLine = false
        while (true) {
            val c = inp.read()
            if (c == -1) return null
            baos.write(c)
            val s = baos.toString(StandardCharsets.US_ASCII.name())
            if (s.endsWith("\r\n\r\n")) {
                emptyLine = true
                break
            }
            if (baos.size() > 32_768) return null
        }
        if (!emptyLine) return null
        val lines = baos.toString(StandardCharsets.US_ASCII.name()).split("\r\n")
        val first = lines.firstOrNull()?.split(" ") ?: return null
        if (first.size < 2) return null
        val headers = LinkedHashMap<String, String>()
        for (line in lines.drop(1)) {
            val idx = line.indexOf(':')
            if (idx > 0) {
                headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
        }
        return HttpReq(first[1], headers)
    }

    private fun parseQueryParam(query: String, key: String): String? {
        if (query.isBlank()) return null
        for (pair in query.split('&')) {
            val idx = pair.indexOf('=')
            val k = if (idx >= 0) pair.substring(0, idx) else pair
            if (k == key) {
                val raw = if (idx >= 0) pair.substring(idx + 1) else ""
                return URLDecoder.decode(raw, StandardCharsets.UTF_8.name())
            }
        }
        return null
    }

    private fun profileTestHtml(setVal: String?): String {
        val setEscaped = setVal?.replace("'", "") ?: ""
        return """
            <!doctype html>
            <html>
            <head><meta charset="utf-8"><title>Profile Isolation Test</title></head>
            <body>
            <pre id="state">loading</pre>
            <script>
            (function() {
              function readState() {
                var m = document.cookie.match(/(?:^|;\s*)msu_prof=([^;]+)/);
                return JSON.stringify({
                  cookie: m ? m[1] : "",
                  ls: window.localStorage.getItem("msu_acct") || ""
                });
              }
              var before = readState();
              var nextVal = "$setEscaped";
              if (nextVal) {
                document.cookie = "msu_prof=" + nextVal + "; path=/; SameSite=Lax";
                window.localStorage.setItem("msu_acct", nextVal);
              }
              var after = readState();
              window.__profileResult = JSON.stringify({
                before: JSON.parse(before),
                after: JSON.parse(after)
              });
              document.getElementById("state").textContent = window.__profileResult;
            })();
            </script>
            </body>
            </html>
        """.trimIndent()
    }

    private fun fakeColabHtml(withCard: Boolean, code: String): String {
        val cardHtml = if (withCard && code.isNotBlank()) {
            """
            <section class="msu-card" data-state="connected">
              <input aria-label="Connection code" value="$code" readonly />
              <a href="motionsalt-upscaler://connect?code=$code">Continue in MotionSalt</a>
            </section>
            """.trimIndent()
        } else {
            ""
        }
        return """
            <!doctype html>
            <html>
            <head><meta charset="utf-8"><title>Fake Colab Notebook</title></head>
            <body>
            <h1>MotionSalt Fake Colab</h1>
            <div id="status">connecting</div>
            <div id="count">0</div>
            $cardHtml
            <script>
            (function() {
              var seq = 0;
              var ws = new WebSocket("ws://127.0.0.1:$port/ws");
              function sendPing() {
                if (ws.readyState === 1) {
                  seq += 1;
                  ws.send(JSON.stringify({
                    seq: seq,
                    vis: document.visibilityState,
                    hidden: document.hidden,
                    t: Date.now()
                  }));
                  document.getElementById("count").textContent = String(seq);
                }
              }
              ws.onopen = function() {
                document.getElementById("status").textContent = "connected";
                sendPing();
                setInterval(sendPing, 1000);
              };
            })();
            </script>
            </body>
            </html>
        """.trimIndent()
    }
}
