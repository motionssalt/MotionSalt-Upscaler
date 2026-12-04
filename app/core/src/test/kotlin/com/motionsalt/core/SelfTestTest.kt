package com.motionsalt.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SelfTestTest {
    @Test fun parsesChecksAndMapsStates() {
        val r = JSONObject("""{"state":"done","summary":"ok","checks":[{"id":"a","title":"GPU","state":"pass","message":null,"took_s":0.5},{"id":"b","title":"Disk","state":"fail","message":"low"},{"id":"c","title":"X","state":"skip"},{"id":"d","title":"Y","state":"running"}]}""")
        val s = SelfTestStatus.parse(r)
        assertTrue(s.finished); assertEquals(1, s.failedCount)
        assertEquals(listOf("done", "failed", "skipped", "running"), s.checks.map { it.stepState })
        assertNull(s.checks[0].message)
    }
    @Test fun idleWhenEmpty() { val s = SelfTestStatus.parse(JSONObject("{}")); assertEquals("idle", s.state); assertFalse(s.finished); assertTrue(s.checks.isEmpty()) }
}
