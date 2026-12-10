package com.motionsalt.core

import org.junit.Assert.*
import org.junit.Test

class LossVerdictTest {
    private fun run(n: Int, f: (Int) -> VitalsSample) = (1..n).map(f)
    private val fmt: (Long) -> String = { "12:34:56" }

    @Test fun healthyIdleThenSilence() {
        val v = LossVerdicts.decide(run(60) { sample(it.toLong()) }, format = fmt)
        assertEquals(LossKind.HEALTHY_SILENT, v.kind); assertEquals(LossVerdicts.T_HEALTHY, v.text); assertEquals(60_000L, v.lastSignalMs)
    }

    @Test fun healthyBusyThenSilence() {
        val v = LossVerdicts.decide(run(60) { sample(it.toLong(), busy = true, hb = 1.0, gpuUsed = 9000, job = VitalsJob("j", "Pass 1 of 2", 40.0)) }, format = fmt)
        assertEquals(LossKind.HEALTHY_SILENT, v.kind)
    }

    @Test fun ramNearTheLimitMeansOutOfMemory() {
        val v = LossVerdicts.decide(run(60) { sample(it.toLong(), ram = if (it > 55) 12000 else 4000) })
        assertEquals(LossKind.OUT_OF_MEMORY, v.kind); assertEquals(LossVerdicts.T_OOM, v.text)
    }

    @Test fun littleFreeRamMeansOutOfMemoryEvenOnASmallMachine() {
        assertEquals(LossKind.OUT_OF_MEMORY, LossVerdicts.decide(listOf(sample(1, ram = 7000, ramTotal = 7800))).kind)
    }

    @Test fun gpuMemoryNearTheLimitMeansOutOfMemory() {
        assertEquals(LossKind.OUT_OF_MEMORY, LossVerdicts.decide(run(10) { sample(it.toLong(), gpuUsed = 14900, gpuTotal = 15100) }).kind)
    }

    @Test fun theMemoryGuardsCriticalLevelCounts() {
        assertEquals(LossKind.OUT_OF_MEMORY, LossVerdicts.decide(run(10) { sample(it.toLong(), mem = if (it == 9) "critical" else "ok") }).kind)
    }

    @Test fun memoryPressureEarlierThanTheLookbackIsNotBlamed() {
        val v = LossVerdicts.decide(run(60) { sample(it.toLong(), ram = if (it < 20) 12500 else 3000) })
        assertEquals(LossKind.HEALTHY_SILENT, v.kind)
    }

    @Test fun tunnelDownInTheLastSample() {
        val v = LossVerdicts.decide(run(20) { sample(it.toLong(), alive = it < 20) })
        assertEquals(LossKind.TUNNEL_STOPPED, v.kind); assertEquals(LossVerdicts.T_TUNNEL, v.text)
    }

    @Test fun aTunnelThatKeptRestartingBeforeTheEnd() {
        val v = LossVerdicts.decide(run(40) { sample(it.toLong(), restarts = if (it > 33) 1 else 0) })
        assertEquals(LossKind.TUNNEL_STOPPED, v.kind)
    }

    @Test fun aRestartLongAgoIsNotBlamed() {
        val v = LossVerdicts.decide(run(100) { sample(it.toLong(), restarts = if (it > 10) 1 else 0) })
        assertEquals(LossKind.HEALTHY_SILENT, v.kind)
    }

    @Test fun busyWithAStuckEngineIsNotCalledHealthy() {
        val v = LossVerdicts.decide(run(20) { sample(it.toLong(), busy = true, hb = 200.0) }, format = fmt)
        assertEquals(LossKind.NO_SIGNAL, v.kind); assertEquals("No signal since 12:34:56.", v.text)
    }

    @Test fun noVitalsAtAllUsesTheFallbackTime() {
        val v = LossVerdicts.decide(emptyList(), fallbackSignalMs = 5000, format = fmt)
        assertEquals(LossKind.NO_SIGNAL, v.kind); assertEquals("No signal since 12:34:56.", v.text); assertEquals(5000L, v.lastSignalMs)
        assertEquals("No signal from Colab.", LossVerdicts.decide(emptyList()).text)
    }

    @Test fun colabsOwnLastWordsWin() {
        val healthy = run(30) { sample(it.toLong()) }
        assertEquals(LossKind.STOPPED_BY_USER, LossVerdicts.decide(healthy, Verdict.STOPPED_BY_USER, true).kind)
        assertEquals(LossKind.CELL_STOPPED, LossVerdicts.decide(healthy, Verdict.CELL_STOPPED, true).kind)
        assertEquals(LossKind.CRASHED, LossVerdicts.decide(healthy, Verdict.CRASHED, true).kind)
        assertEquals(LossKind.RUNTIME_STOPPED, LossVerdicts.decide(healthy, Verdict.RUNTIME_STOPPED, true).kind)
        assertEquals(LossKind.OUT_OF_MEMORY, LossVerdicts.decide(healthy, Verdict.OUT_OF_MEMORY, false).kind)
        assertEquals(LossKind.TUNNEL_STOPPED, LossVerdicts.decide(healthy, Verdict.TUNNEL_DOWN, false).kind)
    }

    @Test fun anOldSilentWorkerAnswerDoesNotOverrideHealthyVitals() {
        val healthy = run(30) { sample(it.toLong()) }
        assertEquals(LossKind.HEALTHY_SILENT, LossVerdicts.decide(healthy, Verdict.RUNTIME_STOPPED, false).kind)
        assertEquals(LossKind.HEALTHY_SILENT, LossVerdicts.decide(healthy, Verdict.NO_SIGNAL, false).kind)
    }

    @Test fun oldNotebookWithAWorkerVerdictOnly() {
        assertEquals(LossKind.OUT_OF_MEMORY, LossVerdicts.decide(emptyList(), Verdict.OUT_OF_MEMORY).kind)
    }
}
