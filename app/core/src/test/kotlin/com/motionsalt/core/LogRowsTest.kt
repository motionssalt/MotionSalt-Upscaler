package com.motionsalt.core

import org.junit.Assert.*
import org.junit.Test

class LogRowsTest {
    private fun e(seq: Long, kind: String = "log", stage: String = "", level: String = "info") = LogEvent(seq, seq.toDouble(), kind, level, "setup", stage, "m$seq")

    @Test fun stageHeaderOnlyWhenStageChanges() {
        val rows = LogRows.build(listOf(e(1, stage = "pip"), e(2, stage = "pip"), e(3, stage = "weights")))
        assertEquals(listOf("Header", "Line", "Line", "Header", "Line"), rows.map { it::class.simpleName })
    }
    @Test fun heartbeatRunsCollapseIntoOneRow() {
        val rows = LogRows.build(listOf(e(1), e(2, "heartbeat"), e(3, "heartbeat"), e(4, "heartbeat"), e(5)))
        val beats = rows.filterIsInstance<LogRow.Beats>().single()
        assertEquals(3, beats.count); assertEquals(2L, beats.firstSeq); assertEquals(4.0, beats.lastTs, 0.0)
        assertEquals(3, rows.size)
    }
    @Test fun keysAreUniqueForStableListPositions() {
        val rows = LogRows.build((1L..200L).map { e(it, if (it % 7 == 0L) "heartbeat" else "log", if (it < 100) "a" else "b") })
        assertEquals(rows.size, rows.map { it.key }.toSet().size)
    }
    @Test fun fiftyThousandEventsBuildQuickly() {
        val events = (1L..50_000L).map { e(it, if (it % 10 >= 7L) "heartbeat" else "log", "s${it / 5000}") }
        val t = System.nanoTime(); val rows = LogRows.build(events); val ms = (System.nanoTime() - t) / 1_000_000
        assertTrue("took $ms ms", ms < 1500); assertTrue(rows.size < events.size)
    }
}
