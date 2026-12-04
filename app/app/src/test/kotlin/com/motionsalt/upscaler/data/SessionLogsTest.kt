package com.motionsalt.upscaler.data

import com.motionsalt.core.LogEvent
import com.motionsalt.upscaler.LogFilter
import com.motionsalt.upscaler.SessionLogs
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SessionLogsTest {
    private fun ev(i: Long, level: String = "info", kind: String = "log", source: String = "pip", msg: String = "line $i") = LogEvent(i, 1_760_000_000.0 + i, kind, level, source, "s", msg)

    @Test fun filtersSearchAndResumeFromSeq() {
        val logs = SessionLogs(RuntimeEnvironment.getApplication())
        logs.put("sess", (1L..100L).map { ev(it, if (it % 10 == 0L) "error" else "info", if (it % 7 == 0L) "heartbeat" else "log", if (it % 2 == 0L) "gpu" else "pip", "Message number $it") })
        assertEquals(100L, logs.last("sess"))
        assertEquals(0L, logs.last("other"))
        assertTrue(logs.page("sess", LogFilter(), limit = 500).none { it.kind == "heartbeat" })
        assertTrue(logs.page("sess", LogFilter(beats = true), limit = 500).any { it.kind == "heartbeat" })
        assertEquals(listOf(10L, 20L, 30L), logs.page("sess", LogFilter(level = "error"), limit = 3, before = 31).map { it.seq })
        assertTrue(logs.page("sess", LogFilter(source = "gpu"), limit = 500).all { it.source == "gpu" })
        assertTrue(logs.page("sess", LogFilter(query = "NUMBER 42"), limit = 500).isEmpty())
        assertEquals(listOf(42L), logs.page("sess", LogFilter(query = "NUMBER 42", beats = true), limit = 500).map { it.seq })
        logs.put("sess", listOf(ev(100), ev(101)))
        assertEquals("duplicates are ignored, new lines stored", 101L, logs.last("sess"))
        val out = ByteArrayOutputStream(); logs.write("sess", LogFilter(level = "error", beats = true), out)
        assertEquals(10, out.toString().trim().lines().size)
    }

    @Test fun fiftyThousandLinesPageQuicklyAndInOrder() {
        val logs = SessionLogs(RuntimeEnvironment.getApplication())
        (0 until 50).forEach { b -> logs.put("big", ((b * 1000L + 1)..((b + 1) * 1000L)).map { ev(it, if (it % 100 == 0L) "warn" else "info") }) }
        assertEquals(50_000L, logs.last("big"))
        var t = System.nanoTime()
        val newest = logs.page("big", LogFilter(), limit = 500)
        val newestMs = (System.nanoTime() - t) / 1_000_000
        assertEquals(500, newest.size); assertEquals(50_000L, newest.last().seq); assertEquals(newest.map { it.seq }, newest.map { it.seq }.sorted())
        t = System.nanoTime()
        val older = logs.page("big", LogFilter(), before = newest.first().seq, limit = 500)
        val olderMs = (System.nanoTime() - t) / 1_000_000
        assertEquals(newest.first().seq - 1, older.last().seq)
        t = System.nanoTime()
        val hits = logs.page("big", LogFilter(query = "line 49999"), limit = 500)
        val searchMs = (System.nanoTime() - t) / 1_000_000
        assertEquals(49_999L, hits.single().seq)
        assertTrue("newest $newestMs ms, older $olderMs ms", newestMs < 1500 && olderMs < 1500)
        assertTrue("search $searchMs ms", searchMs < 4000)
    }
}
