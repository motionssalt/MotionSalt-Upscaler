package com.motionsalt.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LogEventTest {
    @Test fun parseFiftyThousandProtocolLinesAndResume() {
        val seen=linkedMapOf<Long,LogEvent>()
        for(i in 1L..50000L) {
            val event=LogEvent.decode(JSONObject("""{"seq":$i,"kind":"log","message":"frame $i","source":"engine"}"""))!!
            seen[event.seq]=event
        }
        assertEquals(50000L,seen.keys.maxOrNull())
        assertEquals(50000,seen.values.count{it.source=="engine" && it.message.contains("frame")})
        assertEquals("frame 50000",seen[50000L]?.message)
        assertNull(LogEvent.decode(JSONObject("""{"kind":"ping"}""")))
    }
}
