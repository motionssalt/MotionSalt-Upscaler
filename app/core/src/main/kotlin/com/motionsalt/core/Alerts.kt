package com.motionsalt.core

import org.json.JSONArray
import org.json.JSONObject

/** Where a tapped alert goes. Encoded as a short string in the notification's intent. */
sealed interface AlertTarget {
    data object Setup : AlertTarget
    data class Result(val jobId: String) : AlertTarget
    data class Log(val jobId: String?) : AlertTarget
    data object Ended : AlertTarget
    data object ColabHost : AlertTarget
    data object ConfirmStop : AlertTarget

    fun encode(): String = when (this) {
        Setup -> "setup"
        is Result -> "result:$jobId"
        is Log -> if (jobId == null) "log" else "log:$jobId"
        Ended -> "ended"
        ColabHost -> "colab_host"
        ConfirmStop -> "confirm_stop"
    }

    companion object {
        private val id = Regex("[0-9a-f]{16}")
        fun decode(v: String?): AlertTarget? = when {
            v == null -> null
            v == "setup" -> Setup
            v == "ended" -> Ended
            v == "colab_host" -> ColabHost
            v == "confirm_stop" -> ConfirmStop
            v == "log" -> Log(null)
            v.startsWith("log:") -> v.removePrefix("log:").takeIf { id.matches(it) }?.let { Log(it) }
            v.startsWith("result:") -> v.removePrefix("result:").takeIf { id.matches(it) }?.let { Result(it) }
            else -> null
        }
    }
}

enum class AlertKind { SetupDone, JobDone, JobFailed, SessionLost, SessionRecovered, ColabDisconnected }

data class Alert(val id: String, val kind: AlertKind, val title: String, val text: String, val target: AlertTarget, val jobId: String? = null)

/**
 * Remembers which events were already announced (so a reconnect, a replayed event or an app restart never
 * announces the same thing twice) and which work was seen running (so a result that arrives while the app
 * process was dead is still announced once). Both lists are bounded. [onChange] persists it.
 */
class NotifyLedger(saved: String? = null, private val limit: Int = 200, private val onChange: (String) -> Unit = {}) {
    private val notified = LinkedHashSet<String>()
    private val active = LinkedHashSet<String>()

    init {
        runCatching {
            val j = JSONObject(saved ?: return@runCatching)
            j.optJSONArray("n")?.let { a -> for (i in 0 until a.length()) notified += a.optString(i) }
            j.optJSONArray("a")?.let { a -> for (i in 0 until a.length()) active += a.optString(i) }
        }
    }

    @Synchronized fun tryNotify(id: String): Boolean {
        if (!notified.add(id)) return false
        while (notified.size > limit) notified.remove(notified.first())
        changed(); return true
    }

    @Synchronized fun wasNotified(id: String) = id in notified
    @Synchronized fun markActive(key: String) { if (active.add(key)) { while (active.size > limit) active.remove(active.first()); changed() } }
    @Synchronized fun wasActive(key: String) = key in active
    @Synchronized fun serialize(): String = JSONObject().put("n", JSONArray(notified.toList())).put("a", JSONArray(active.toList())).toString()
    private fun changed() = onChange(serialize())
}

/** What the planner looks at; built from the live session state. */
data class AlertInput(
    val sessionId: String, val connected: Boolean, val ended: Boolean, val endedText: String?,
    val reachable: Boolean, val failures: Int, val setupState: String?, val jobs: List<Job>?, val nowMs: Long,
)

/**
 * Turns session changes into at most one alert per real event. It only reacts to what it saw change
 * (running -> done, running -> failed, connected -> ended, lost -> back), never to a state it merely finds on
 * the first look, so connecting to a session whose work finished earlier is silent.
 */
class AlertPlanner(private val ledger: NotifyLedger) {
    private var setupBefore: String? = null
    private val jobsBefore = HashMap<String, String>()
    private var lostSinceMs: Long? = null

    fun plan(i: AlertInput): List<Alert> {
        val out = ArrayList<Alert>()
        val sid = i.sessionId
        if (i.ended) {
            if (ledger.tryNotify("lost:$sid")) out += Alert("lost:$sid", AlertKind.SessionLost, "Colab session ended", i.endedText ?: "The connection to Colab was lost.", AlertTarget.Ended)
            return out
        }
        if (!i.connected) return out

        val setup = i.setupState
        if (setup == "running") ledger.markActive("setup:$sid")
        if (setup == "done" && (setupBefore == "running" || (setupBefore == null && ledger.wasActive("setup:$sid"))) && ledger.tryNotify("setup:$sid"))
            out += Alert("setup:$sid", AlertKind.SetupDone, "Setup complete", "Setup complete. Ready to upscale.", AlertTarget.Setup)
        if (setup != null) setupBefore = setup

        i.jobs?.forEach { job ->
            val key = "job:${job.id}"
            if (job.active) ledger.markActive(key)
            val before = jobsBefore[job.id]
            val sawActive = (before != null && before in ACTIVE) || (before == null && ledger.wasActive(key))
            if (sawActive && job.state == "completed" && ledger.tryNotify("$key:completed")) {
                out += Alert("$key:completed", AlertKind.JobDone, "Upscale finished", (job.outputName ?: "Your result") + " is ready. Tap to view and download.", AlertTarget.Result(job.id), job.id)
            }
            if (sawActive && job.state == "failed" && ledger.tryNotify("$key:failed")) {
                out += Alert("$key:failed", AlertKind.JobFailed, "Upscale failed", reason(job.error), AlertTarget.Log(job.id), job.id)
            }
            jobsBefore[job.id] = job.state
        }

        val lost = !i.reachable && i.failures >= 3
        if (lost && lostSinceMs == null) lostSinceMs = i.nowMs
        if (i.reachable && lostSinceMs != null) {
            val since = lostSinceMs!!
            lostSinceMs = null
            if (i.nowMs - since >= RECOVERED_AFTER_MS && ledger.tryNotify("recovered:$sid:${since / 1000}"))
                out += Alert("recovered:$sid:${since / 1000}", AlertKind.SessionRecovered, "Session recovered", "Reconnected to Colab. Your job kept running.", AlertTarget.Log(null))
        }
        return out
    }

    private fun reason(e: String?): String = (e ?: "The job stopped with an error.").replace('\n', ' ').trim().let { if (it.length <= 120) it else it.take(119) + "…" }

    companion object {
        private val ACTIVE = setOf("queued", "running", "paused")
        const val RECOVERED_AFTER_MS = 20_000L
    }
}
