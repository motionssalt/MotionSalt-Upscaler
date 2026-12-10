package com.motionsalt.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

private const val JID = "0123456789abcdef"

fun alertJob(state: String, id: String = JID, error: String? = null, name: String? = "clip.mkv"): Job = Job.parse(JSONObject(
    """{"id":"$id","source_id":"s","state":"$state","error":${if (error != null) """{"code":"x","message":"$error"}""" else "null"},
      "output":${if (name != null && state == "completed") """{"filename":"$name","size_bytes":10,"kind":"video","mime":"video/mp4"}""" else "null"}}""",
))

class AlertsTest {
    private fun input(sid: String = "s1", setup: String? = "done", jobs: List<Job>? = emptyList(), reachable: Boolean = true, failures: Int = 0, ended: Boolean = false, text: String? = null, now: Long = 0) =
        AlertInput(sid, !ended, ended, text, reachable, failures, setup, jobs, now)

    @Test fun targetsRoundTripAndRejectGarbage() {
        for (t in listOf(AlertTarget.Setup, AlertTarget.Ended, AlertTarget.ColabHost, AlertTarget.Log(null), AlertTarget.Log(JID), AlertTarget.Result(JID))) assertEquals(t, AlertTarget.decode(t.encode()))
        assertNull(AlertTarget.decode("result:../../x")); assertNull(AlertTarget.decode("nonsense")); assertNull(AlertTarget.decode(null))
    }

    @Test fun setupFinishedOnceEvenAfterReplay() {
        val p = AlertPlanner(NotifyLedger())
        assertTrue(p.plan(input(setup = "idle")).isEmpty())
        assertTrue(p.plan(input(setup = "running")).isEmpty())
        val a = p.plan(input(setup = "done")).single()
        assertEquals(AlertKind.SetupDone, a.kind); assertEquals("Setup complete. Ready to upscale.", a.text); assertEquals(AlertTarget.Setup, a.target)
        assertTrue(p.plan(input(setup = "done")).isEmpty())
        p.plan(input(setup = "running")); assertTrue("replayed running->done must not announce again", p.plan(input(setup = "done")).isEmpty())
    }

    @Test fun connectingToAnAlreadyFinishedSessionIsSilent() {
        val p = AlertPlanner(NotifyLedger())
        assertTrue(p.plan(input(setup = "done", jobs = listOf(alertJob("completed")))).isEmpty())
    }

    @Test fun jobFinishedOnceWithNameAndResultTarget() {
        val p = AlertPlanner(NotifyLedger())
        assertTrue(p.plan(input(jobs = listOf(alertJob("queued")))).isEmpty())
        assertTrue(p.plan(input(jobs = listOf(alertJob("running")))).isEmpty())
        val a = p.plan(input(jobs = listOf(alertJob("completed")))).single()
        assertEquals(AlertKind.JobDone, a.kind); assertTrue(a.text.contains("clip.mkv")); assertEquals(AlertTarget.Result(JID), a.target); assertEquals(JID, a.jobId)
        assertTrue(p.plan(input(jobs = listOf(alertJob("completed")))).isEmpty())
    }

    @Test fun jobFailedHasAShortReasonAndOpensTheLog() {
        val p = AlertPlanner(NotifyLedger())
        p.plan(input(jobs = listOf(alertJob("running"))))
        val a = p.plan(input(jobs = listOf(alertJob("failed", error = "CUDA out of memory\\n" + "x".repeat(300))))).single()
        assertEquals(AlertKind.JobFailed, a.kind); assertEquals(AlertTarget.Log(JID), a.target)
        assertTrue(a.text.length <= 120 && !a.text.contains('\n') && a.text.startsWith("CUDA out of memory"))
    }

    @Test fun cancelledJobsDoNotAlert() {
        val p = AlertPlanner(NotifyLedger())
        p.plan(input(jobs = listOf(alertJob("running"))))
        assertTrue(p.plan(input(jobs = listOf(alertJob("cancelled")))).isEmpty())
    }

    @Test fun twoJobsGetTheirOwnAlerts() {
        val p = AlertPlanner(NotifyLedger())
        val b = "fedcba9876543210"
        p.plan(input(jobs = listOf(alertJob("running"), alertJob("queued", id = b))))
        val first = p.plan(input(jobs = listOf(alertJob("completed"), alertJob("running", id = b)))).single()
        assertEquals(JID, first.jobId)
        val second = p.plan(input(jobs = listOf(alertJob("completed"), alertJob("completed", id = b)))).single()
        assertEquals(b, second.jobId)
    }

    @Test fun anAppRestartStillAnnouncesWhatFinishedWhileItWasDeadButOnlyOnce() {
        var saved: String? = null
        val ledger1 = NotifyLedger(onChange = { saved = it })
        AlertPlanner(ledger1).plan(input(jobs = listOf(alertJob("running"))))
        // process killed; a new planner starts from the persisted ledger and first sees the finished job
        val p2 = AlertPlanner(NotifyLedger(saved, onChange = { saved = it }))
        val a = p2.plan(input(jobs = listOf(alertJob("completed")))).single()
        assertEquals(AlertKind.JobDone, a.kind)
        val p3 = AlertPlanner(NotifyLedger(saved))
        assertTrue("same event after a second restart", p3.plan(input(jobs = listOf(alertJob("completed")))).isEmpty())
    }

    @Test fun sessionLostOncePerSessionWithTheVerdictText() {
        val p = AlertPlanner(NotifyLedger())
        val a = p.plan(input(ended = true, text = "Colab probably ran out of memory.")).single()
        assertEquals(AlertKind.SessionLost, a.kind); assertEquals("Colab probably ran out of memory.", a.text); assertEquals(AlertTarget.Ended, a.target)
        assertEquals(AlertTarget.ColabHost, AlertTarget.decode(AlertTarget.ColabHost.encode()))
        assertTrue(p.plan(input(ended = true, text = "x")).isEmpty())
        assertEquals(1, AlertPlanner(NotifyLedger(p.let { "{}" })).plan(input(sid = "other", ended = true, text = "y")).size)
    }

    @Test fun recoveredOnlyAfterARealOutage() {
        val p = AlertPlanner(NotifyLedger())
        assertTrue(p.plan(input(reachable = false, failures = 3, now = 1_000)).isEmpty())
        assertTrue("a blip is not worth an alert", p.plan(input(now = 10_000)).isEmpty())
        p.plan(input(reachable = false, failures = 5, now = 100_000))
        val a = p.plan(input(now = 200_000)).single()
        assertEquals(AlertKind.SessionRecovered, a.kind)
        assertTrue(p.plan(input(now = 201_000)).isEmpty())
    }

    @Test fun twoFailedPollsAreNotAnOutage() {
        val p = AlertPlanner(NotifyLedger())
        p.plan(input(reachable = false, failures = 2, now = 1_000))
        assertTrue(p.plan(input(now = 200_000)).isEmpty())
    }

    @Test fun ledgerIsBounded() {
        val l = NotifyLedger(limit = 5)
        for (i in 1..20) l.tryNotify("e$i")
        assertFalse(l.wasNotified("e1")); assertTrue(l.wasNotified("e20"))
        assertTrue(JSONObject(l.serialize()).getJSONArray("n").length() <= 5)
    }
}
