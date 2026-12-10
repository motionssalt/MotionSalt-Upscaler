package com.motionsalt.upscaler.data

import android.app.Application
import com.motionsalt.core.Health
import com.motionsalt.core.Job
import com.motionsalt.core.Pairing
import com.motionsalt.core.Protocol
import com.motionsalt.core.ReconnectPolicy
import com.motionsalt.core.RvAnswer
import com.motionsalt.core.Step
import com.motionsalt.core.DiagnosticsReport
import com.motionsalt.core.LinkState
import com.motionsalt.core.ConnectionHealthMonitor
import com.motionsalt.core.LossVerdict
import com.motionsalt.core.LossVerdicts
import com.motionsalt.core.Verdict
import com.motionsalt.core.VitalsStore
import com.motionsalt.core.VerdictText
import com.motionsalt.core.classify
import com.motionsalt.core.SessionSnapshot
import com.motionsalt.core.SetupStatus
import com.motionsalt.core.a
import com.motionsalt.upscaler.Api
import com.motionsalt.upscaler.ApiFailure
import com.motionsalt.upscaler.BuildConfig
import com.motionsalt.upscaler.SessionLogs
import com.motionsalt.upscaler.SessionService
import com.motionsalt.upscaler.collectSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job as CoJob
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class Phase { None, Connecting, Connected, Ended, Disconnected }
enum class ConnectIssue { Invalid, Insecure, Unreachable, WrongSession, Unauthorized, AppOutdated, NotebookOutdated, Other }

/** Live heartbeat telemetry; never shown as raw text. */
data class Beat(val sinceOutputS: Double?, val gpuUtil: Int?, val atMs: Long)

data class SessionState(
    val phase: Phase = Phase.None,
    val pairing: Pairing? = null,
    val issue: ConnectIssue? = null,
    val issueDetail: String? = null,
    val fromDeepLink: Boolean = false,
    val reachable: Boolean = true,
    val failures: Int = 0,
    val health: Health? = null,
    val setup: SetupStatus? = null,
    /** null while the first jobs request is still in flight (UI shows skeletons). */
    val jobs: List<Job>? = null,
    val latestLine: String? = null,
    val beat: Beat? = null,
    val lastOkMs: Long = 0,
    val lastRxMs: Long = 0,
    val lastRttMs: Long? = null,
    val connectedAtMs: Long = 0,
    val serverUptimeS: Long? = null,
    val linkState: LinkState = LinkState.Live,
    val finishedJobId: String? = null,
    val reconnecting: Boolean = false,
    val reconnectFailed: Boolean = false,
    val canPause: Boolean? = null,
    /** Filled when the session ends and the rendezvous service knows something. */
    val verdict: Verdict? = null,
    val lastSignalMs: Long? = null,
    val lastState: String? = null,
    val diagnostics: String? = null,
    /** Why the session was lost, from the one-second vitals kept on this phone plus any black-box verdict. */
    val loss: LossVerdict? = null,
    val stopConfirmVisible: Boolean = false,
    val stopInProgress: Boolean = false,
    val stoppedWithUnreachableColab: Boolean = false,
    val stoppedWithNoPairing: Boolean = false,
) {
    val activeJob: Job? get() = jobs?.firstOrNull { it.active }
    fun snapshot(nowMs: Long = System.currentTimeMillis()) = SessionSnapshot(
        reachable, failures, health, setup, activeJob, latestLine, if (lastOkMs == 0L) 0 else ((nowMs - lastOkMs) / 1000).coerceAtLeast(0), finishedJobId,
    )
}

/**
 * Process-wide owner of the connected session: health/setup/jobs polling, the log collector, and the foreground service lifecycle.
 * The UI and the notification both read [state]; nothing else polls /health.
 */
object SessionRepository {
    private lateinit var app: Application
    lateinit var prefs: AppPrefs; private set
    lateinit var logs: SessionLogs; private set
    /** The last ~15 minutes of one-second Colab vitals, kept on disk so they survive the app being killed. */
    lateinit var vitals: VitalsStore; private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = _state
    private val _logTick = MutableStateFlow(0L)
    /** Highest log seq stored so far; the log screen refreshes when it changes. */
    val logTick: StateFlow<Long> = _logTick
    private var loop: CoJob? = null
    private var logJob: CoJob? = null
    private val linkMonitor = ConnectionHealthMonitor()
    private val kicks = Channel<Unit>(Channel.CONFLATED)
    /** Tests point the app at a loopback HTTP fake backend. */
    @Volatile var allowInsecure = false
    @Volatile var pollMs = 2200L
    @Volatile var rendezvousEveryMs = 10_000L
    @Volatile var startService = true

    fun init(application: Application) {
        if (::app.isInitialized) return
        app = application; prefs = AppPrefs(application); logs = SessionLogs(application)
        vitals = VitalsStore(java.io.File(application.filesDir, "vitals"))
    }

    val hasSaved get() = prefs.lastCode != null
    val savedHostHint: String? get() = prefs.lastCode?.let { runCatching { Protocol.parse(it).url.removePrefix("https://").removePrefix("http://").take(6) + "…" }.getOrNull() }

    fun kick() { kicks.trySend(Unit) }

    private fun fail(issue: ConnectIssue, detail: String? = null, deep: Boolean = false) {
        _state.value = SessionState(phase = Phase.None, issue = issue, issueDetail = detail, fromDeepLink = deep)
    }

    fun clearIssue() { if (_state.value.phase == Phase.None && _state.value.issue != null) _state.value = SessionState() }

    private fun issueFor(e: ApiFailure): ConnectIssue = when {
        e.offline -> ConnectIssue.Unreachable
        e.http == 401 || e.http == 403 -> ConnectIssue.Unauthorized
        e.http != null && e.http in DEAD_HTTP -> ConnectIssue.Unreachable
        else -> ConnectIssue.Other
    }

    fun restore() {
        if (_state.value.phase != Phase.None || !prefs.sessionActive) return
        prefs.lastCode?.let { connect(it, restoring = true) }
    }

    fun reconnect() { prefs.lastCode?.let { connect(it) } }

    fun forgetSaved() { prefs.lastCode = null; prefs.sessionActive = false }

    fun connect(raw: String, deepLink: Boolean = false, restoring: Boolean = false) {
        var next = runCatching { Protocol.parse(raw) }.getOrElse { fail(ConnectIssue.Invalid, deep = deepLink); return }
        if (!next.url.startsWith("https://") && !allowInsecure) { fail(ConnectIssue.Insecure, deep = deepLink); return }
        loop?.cancel(); logJob?.cancel()
        _state.value = SessionState(phase = Phase.Connecting, pairing = next, fromDeepLink = deepLink)
        loop = scope.launch {
            var saved = raw
            var rvAnswer: RvAnswer? = null
            var rvAt = 0L
            var firstRtt = 0L
            val first = try {
                try {
                    val t0 = System.nanoTime()
                    handshake(next).also { firstRtt = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(0L) }
                } catch (e: ApiFailure) {
                    // The saved address may be old: ask where this session is now before giving up.
                    rvAnswer = Api.rendezvous(usable(next))
                    rvAt = System.currentTimeMillis()
                    val moved = movedTo(next, rvAnswer) ?: throw e
                    next = moved; saved = Protocol.encode(moved)
                    _state.update { it.copy(pairing = moved) }
                    val t0 = System.nanoTime()
                    handshake(moved).also { firstRtt = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(0L) }
                }
            } catch (e: CancellationException) { throw e } catch (e: ApiFailure) {
                val kind = when (e.message) { WRONG -> ConnectIssue.WrongSession; APP_OLD -> ConnectIssue.AppOutdated; NB_OLD -> ConnectIssue.NotebookOutdated; else -> issueFor(e) }
                if (restoring && kind == ConnectIssue.Unreachable) {
                    vitals.open(next.id)
                    end(rvAnswer, rvAt)
                    return@launch
                }
                fail(kind, e.message, deepLink); return@launch
            }
            prefs.lastCode = saved; prefs.sessionActive = true
            vitals.open(next.id)
            val now = System.currentTimeMillis()
            linkMonitor.reset()
            val link = linkMonitor.evaluate(now, now, firstRtt, 0, true)
            _state.update {
                it.copy(
                    phase = Phase.Connected, health = first, lastOkMs = now, lastRxMs = now,
                    lastRttMs = firstRtt, connectedAtMs = now, linkState = link, reachable = true, failures = 0,
                )
            }
            if (startService) SessionService.start(app)
            startLogs(next)
            poll(next)
        }
    }

    private suspend fun handshake(pair: Pairing): Health {
        val r = Api.call(pair, "/health")
        if (r.optString("session_id") != pair.id) throw ApiFailure(WRONG)
        Protocol.compatibility(r.optString("api_version"), r.optString("min_app_version"), BuildConfig.VERSION_NAME)?.let {
            throw ApiFailure(if (it.startsWith("Update the Android")) APP_OLD else NB_OLD)
        }
        return Health.parse(r)
    }

    private fun startLogs(pair: Pairing) {
        logJob?.cancel()
        logJob = scope.launch {
            collectSession(
                pair, logs,
                onVitals = { v ->
                    vitals.append(v)
                    _state.update { s -> s.copy(serverUptimeS = maxOf(s.serverUptimeS ?: 0L, v.upS)) }
                },
                onRx = {
                    val now = System.currentTimeMillis()
                    _state.update { s ->
                        val nextLink = linkMonitor.evaluate(now, now, s.lastRttMs, s.failures, true)
                        s.copy(lastRxMs = now, linkState = nextLink)
                    }
                },
            ) { batch ->
                val line = batch.lastOrNull { it.kind != "heartbeat" && it.kind != "ping" }?.message
                val beat = batch.lastOrNull { it.kind == "heartbeat" }
                _state.update { s -> s.copy(latestLine = line ?: s.latestLine, beat = beat?.let { Beat(it.sinceOutputS, it.gpuUtil, System.currentTimeMillis()) } ?: s.beat) }
                _logTick.value = batch.maxOf { it.seq }
            }
        }
    }

    /** A rendezvous address is only used when it is as safe as the one in a connection code. */
    private fun usable(p: Pairing): Pairing = if (p.rv != null && !p.rv!!.startsWith("https://") && !allowInsecure) p.copy(rv = null) else p

    private fun movedTo(p: Pairing, a: RvAnswer?): Pairing? =
        a?.url?.takeIf { it != p.url && (it.startsWith("https://") || allowInsecure) }?.let { p.copy(url = it) }

    private suspend fun poll(start: Pairing) {
        var pair = usable(start)
        var failures = 0; var deadStreak = 0; var lostAt = 0L; var askedAt = 0L
        var known: RvAnswer? = null; var knownAt = 0L
        // Local-only staleness watcher: keeps connection health accurate if a request stalls without extra HTTP polls.
        val staleTicker = scope.launch {
            while (isActive) {
                delay(2000)
                val cur = _state.value
                if (cur.phase == Phase.Connected) {
                    val last = cur.lastRxMs.takeIf { it > 0 } ?: cur.lastOkMs
                    val nextLink = linkMonitor.evaluate(last, System.currentTimeMillis(), cur.lastRttMs, cur.failures, true)
                    if (nextLink != cur.linkState) _state.update { it.copy(linkState = nextLink) }
                }
            }
        }
        try {
            while (scope.isActive) {
                try {
                    val t0 = System.nanoTime()
                    val h = Health.parse(Api.call(pair, "/health"))
                    val rttMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(0L)
                    if (h.sessionId != pair.id) throw ApiFailure(WRONG)
                    val cur = _state.value
                    val setup = if (h.setupState != "done" || cur.setup?.state != "done") runCatching { SetupStatus.parse(Api.call(pair, "/setup/status")) }.getOrNull() ?: cur.setup else cur.setup
                    val jobs = runCatching { Api.call(pair, "/jobs").a("jobs").map(Job::parse) }.getOrNull() ?: cur.jobs
                    val canPause = cur.canPause ?: runCatching { Api.call(pair, "/capabilities").optJSONObject("features")?.optBoolean("pause", false) }.getOrNull()
                    val finished = cur.activeJob?.id?.let { id -> jobs?.firstOrNull { it.id == id && it.state == "completed" }?.id } ?: cur.finishedJobId
                    failures = 0; deadStreak = 0; lostAt = 0L
                    val now = System.currentTimeMillis()
                    val link = linkMonitor.evaluate(now, now, rttMs, 0, true)
                    _state.update {
                        it.copy(
                            health = h, setup = setup, jobs = jobs, reachable = true, failures = 0,
                            lastOkMs = now, lastRxMs = now, lastRttMs = rttMs, linkState = link,
                            finishedJobId = finished, canPause = canPause,
                        )
                    }
                } catch (e: CancellationException) { throw e } catch (e: ApiFailure) {
                    failures++
                    deadStreak = if (e.http != null && e.http in DEAD_HTTP) deadStreak + 1 else 0
                    val now = System.currentTimeMillis()
                    if (lostAt == 0L) lostAt = now
                    val cur = _state.value
                    val last = cur.lastRxMs.takeIf { it > 0 } ?: cur.lastOkMs
                    val link = linkMonitor.evaluate(last, now, cur.lastRttMs, failures, true)
                    _state.update { it.copy(reachable = false, failures = failures, linkState = link) }
                    if (e.message == WRONG) { end(known, knownAt); return }
                    if (pair.rv == null) {
                        // Notebook without a rendezvous service: same rules as before.
                        if (deadStreak >= 4 || failures >= 20) { end(null, 0); return }
                    } else if (failures >= 3 && now - askedAt >= rendezvousEveryMs) {
                        askedAt = now
                        val answer = Api.rendezvous(pair)
                        if (answer != null) { known = answer; knownAt = now }
                        when (val step = ReconnectPolicy.decide(pair.url, answer, (now - lostAt) / 1000)) {
                            is Step.Switch -> movedTo(pair, answer)?.let { moved ->
                                pair = moved
                                prefs.lastCode = Protocol.encode(moved)
                                _state.update { it.copy(pairing = moved) }
                                startLogs(moved) // resumes from the last stored sequence number
                            }
                            Step.End -> { end(known, knownAt); return }
                            Step.Retry -> Unit
                        }
                    }
                }
                withTimeoutOrNull(pollMs) { kicks.receive() }
            }
        } finally {
            staleTicker.cancel()
        }
    }

    private fun end(known: RvAnswer?, knownAt: Long) {
        logJob?.cancel(); prefs.sessionActive = false
        val now = System.currentTimeMillis()
        val silent = known?.let { it.silentS + (now - knownAt) / 1000 }
        val cur = _state.value
        val samples = if (::vitals.isInitialized) vitals.samples() else emptyList()
        val workerVerdict = known?.let { k -> classify(k.diag, silent!!) }
        val loss = LossVerdicts.decide(
            samples, workerVerdict, known?.diag?.optBoolean("final") == true,
            fallbackSignalMs = silent?.let { s -> now - s * 1000 } ?: cur.lastOkMs.takeIf { t -> t > 0 },
        )
        val secrets = listOfNotNull(cur.pairing?.token, prefs.lastCode)
        val job = samples.lastOrNull()?.job
        _state.update {
            it.copy(
                phase = Phase.Ended, reachable = false, reconnecting = false, reconnectFailed = false,
                verdict = workerVerdict, loss = loss,
                lastSignalMs = loss.lastSignalMs ?: it.lastOkMs.takeIf { t -> t > 0 },
                lastState = VerdictText.lastState(known?.diag)
                    ?: job?.let { j -> "Last known: ${j.stage.ifBlank { "Working" }}, ${j.pct.toInt()}% done." },
                diagnostics = DiagnosticsReport.build(
                    BuildConfig.VERSION_NAME, "Android ${android.os.Build.VERSION.RELEASE}, API ${android.os.Build.VERSION.SDK_INT}",
                    loss, samples, now, known?.diag, secrets,
                ),
            )
        }
        loop?.cancel()
    }

    /** Up to three quiet attempts to reach the same Colab session again. */
    fun tryReconnect() {
        val pair = _state.value.pairing ?: prefs.lastCode?.let { runCatching { Protocol.parse(it) }.getOrNull() } ?: return
        val raw = prefs.lastCode
        _state.update { it.copy(reconnecting = true, reconnectFailed = false) }
        scope.launch {
            repeat(3) { attempt ->
                try {
                    val target = movedTo(pair, Api.rendezvous(usable(pair))) ?: pair
                    handshake(target)
                    if (target != pair) connect(Protocol.encode(target)) else if (raw != null) connect(raw) else _state.update { it.copy(reconnecting = false, reconnectFailed = true) }
                    return@launch
                } catch (e: CancellationException) { throw e } catch (_: ApiFailure) { if (attempt < 2) delay(1500) }
            }
            _state.update { it.copy(reconnecting = false, reconnectFailed = true) }
        }
    }

    fun ackFinished() { _state.update { it.copy(finishedJobId = null) } }

    fun requestStopConfirmation() {
        _state.update { it.copy(stopConfirmVisible = true, stopInProgress = false) }
    }

    fun dismissStopConfirmation() {
        _state.update { if (it.stopInProgress) it else it.copy(stopConfirmVisible = false) }
    }

    /** Closes only the app pairing without stopping Colab (secondary quiet option). */
    fun leaveSessionRunning() {
        loop?.cancel(); logJob?.cancel(); prefs.sessionActive = false
        _state.value = SessionState(phase = Phase.Disconnected)
        if (startService && ::app.isInitialized) SessionService.stop(app)
    }

    /** The one confirmed Stop: cancels work, releases Colab runtime, closes browser/service/notifications/pairing. */
    fun stopEverything() {
        if (_state.value.stopInProgress) return
        val pair = _state.value.pairing
        _state.update { it.copy(stopInProgress = true) }
        loop?.cancel(); logJob?.cancel()
        Workspace.reset()
        prefs.lastCode = null
        prefs.sessionActive = false
        scope.launch {
            var backendReached = false
            if (pair != null) {
                backendReached = withTimeoutOrNull(6_000L) {
                    runCatching {
                        Api.call(pair, "/shutdown", "POST", org.json.JSONObject().put("release_runtime", true))
                        true
                    }.getOrDefault(false)
                } ?: false
            }
            com.motionsalt.upscaler.colab.ColabHostManager.stopColabSession()
            if (::app.isInitialized) SessionService.stopAndClearAll(app)
            _state.value = SessionState(
                phase = Phase.Disconnected,
                stoppedWithUnreachableColab = pair != null && !backendReached,
                stoppedWithNoPairing = pair == null,
            )
        }
    }

    fun disconnect(stopColab: Boolean = false) {
        val pair = _state.value.pairing
        loop?.cancel(); logJob?.cancel(); prefs.sessionActive = false
        if (stopColab && pair != null) scope.launch {
            runCatching { Api.call(pair, "/shutdown", "POST", org.json.JSONObject().put("release_runtime", true)) }
        }
        _state.value = SessionState(phase = Phase.Disconnected)
        if (startService && ::app.isInitialized) SessionService.stop(app)
    }

    /** Back to the connect screen from Disconnected / Ended. */
    fun toConnect() { _state.value = SessionState() }

    private const val WRONG = "wrong_session"
    private const val APP_OLD = "app_outdated"
    private const val NB_OLD = "notebook_outdated"
    private val DEAD_HTTP = setOf(404, 502, 503, 504, 530)
}
