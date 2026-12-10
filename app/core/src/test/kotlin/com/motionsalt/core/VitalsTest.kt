package com.motionsalt.core

import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

fun sample(
    seq: Long, rx: Long = seq * 1000, busy: Boolean = false, ram: Long = 1200, ramTotal: Long = 13000, gpuUsed: Long? = 0, gpuTotal: Long? = 15100,
    alive: Boolean = true, restarts: Int = 0, mem: String? = "ok", hb: Double? = null, exc: String? = null, log: List<String> = emptyList(), job: VitalsJob? = null,
) = VitalsSample(seq, rx, 1_700_000_000 + seq, seq, busy, job, ram, ramTotal, gpuUsed, gpuTotal, 55.0, 0.2, mem, alive, restarts, null, hb, 3, exc, log)

class VitalsTest {
    private val frame = """{"kind":"vitals","vseq":7,"ts":1.5,"d":{"t":1700000000,"up":909,"busy":1,"job":{"id":"ab12cd34","st":"Pass 1 of 2","p":42.5},
        "ram":[1200,13000],"gpu":[100,15100],"disk":55.2,"load":0.19,"mem":"ok","cf":[1,2],"hb":1.2,"lag":3,"exc":"boom","log":["a: one","b: two"]}}"""

    @Test fun decodesAFrame() {
        val s = VitalsSample.fromFrame(JSONObject(frame), 5000)!!
        assertEquals(7L, s.vseq); assertEquals(5000L, s.rxMs); assertEquals(909L, s.upS); assertTrue(s.busy)
        val job = requireNotNull(s.job)
        assertEquals("Pass 1 of 2", job.stage); assertEquals(42.5, job.pct, 0.001)
        assertEquals(1200L, s.ramUsedMb); assertEquals(15100L, s.gpuTotalMb); assertTrue(s.tunnelAlive); assertEquals(2, s.restarts)
        assertEquals(listOf("a: one", "b: two"), s.log); assertEquals("boom", s.exc)
    }

    @Test fun otherFramesAreNotVitals() {
        assertNull(VitalsSample.fromFrame(JSONObject("""{"kind":"ping","ts":1}"""), 1))
        assertNull(VitalsSample.fromFrame(JSONObject("""{"seq":3,"kind":"log"}"""), 1))
        assertNull(VitalsSample.fromFrame(JSONObject("""{"kind":"vitals"}"""), 1))
    }

    @Test fun missingFieldsAreTolerated() {
        val s = VitalsSample.fromFrame(JSONObject("""{"kind":"vitals","vseq":1,"d":{"t":5}}"""), 9)!!
        assertEquals(0L, s.ramTotalMb); assertNull(s.gpuTotalMb); assertTrue(s.tunnelAlive); assertFalse(s.busy); assertTrue(s.log.isEmpty())
    }

    @Test fun wireRoundTrip() {
        val a = VitalsSample.fromFrame(JSONObject(frame), 5000)!!
        val b = VitalsSample.fromWire(a.toWire(), a.vseq, a.rxMs)
        assertEquals(a, b)
    }

    @Test fun ringKeepsOnlyCapacityAndIgnoresReplays() {
        val ring = VitalsRing(10)
        for (i in 1L..25L) assertTrue(ring.add(sample(i)))
        assertEquals(10, ring.size); assertEquals(16L, ring.samples().first().vseq); assertEquals(25L, ring.last()!!.vseq)
        assertFalse(ring.add(sample(25))); assertFalse(ring.add(sample(20)))
        assertEquals(10, ring.size)
    }

    @Test fun ringAcceptsARestartedCounter() {
        val ring = VitalsRing(2000)
        for (i in 1L..2000L) ring.add(sample(i))
        assertTrue(ring.add(sample(1, rx = 9_000_000)))
    }

    @Test fun fifteenMinutesAtOneHertzFit() { assertEquals(900, VitalsRing().capacity) }

    private fun tmp(): File = File.createTempFile("vit", "").let { it.delete(); it.mkdirs(); it }

    @Test fun storeSurvivesAProcessRestart() {
        val dir = tmp()
        val a = VitalsStore(dir, 50).open("sess1")
        for (i in 1L..30L) a.append(sample(i, log = if (i == 30L) listOf("x: last") else emptyList()))
        a.close()
        val b = VitalsStore(dir, 50).open("sess1")
        assertEquals(30, b.samples().size); assertEquals(listOf("x: last"), b.last()!!.log)
        b.append(sample(31)); b.close()
        assertEquals(31, VitalsStore(dir, 50).open("sess1").samples().size)
    }

    @Test fun storeCompactsAndStaysBounded() {
        val dir = tmp()
        val st = VitalsStore(dir, 20).open("s")
        for (i in 1L..200L) st.append(sample(i))
        st.close()
        val f = dir.listFiles()!!.single { it.name.startsWith("vitals-") && !it.name.endsWith(".tmp") }
        assertTrue(f.readLines().size <= 61)
        val again = VitalsStore(dir, 20).open("s")
        assertEquals(20, again.samples().size); assertEquals(200L, again.last()!!.vseq)
    }

    @Test fun anotherSessionReplacesTheStore() {
        val dir = tmp()
        val st = VitalsStore(dir, 20).open("one"); st.append(sample(1)); st.close()
        val two = VitalsStore(dir, 20).open("two")
        assertTrue(two.samples().isEmpty())
        assertEquals(0, dir.listFiles()!!.count { it.name.contains("one") })
    }

    @Test fun aDamagedLineIsSkipped() {
        val dir = tmp()
        val st = VitalsStore(dir, 20).open("s"); st.append(sample(1)); st.append(sample(2)); st.close()
        val f = dir.listFiles()!!.single(); f.appendText("{not json\n")
        assertEquals(2, VitalsStore(dir, 20).open("s").samples().size)
    }
}
