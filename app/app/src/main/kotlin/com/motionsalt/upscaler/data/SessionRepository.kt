package com.motionsalt.upscaler.data

import android.app.Application
import com.motionsalt.core.Health
import com.motionsalt.core.Job
import com.motionsalt.core.Pairing
import com.motionsalt.core.Protocol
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
    val finishedJobId: String? = null,
    val reconnecting: Boolean = false,
    val reconnectFailed: Boolean = false,
    val canPause: Boolean? = null,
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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = _state
    private val _logTick = MutableStateFlow(0L)
    /** Highest log seq stored so far; the log screen refreshes when it changes. */
    val logTick: StateFlow<Long> = _logTick
    private var loop: CoJob? = null
    private var logJob: CoJob? = null
    private val kicks = Channel<Unit>(Channel.CONFLATED)
    /** Tests point the app at a loopback HTTP fake backend. */
    @Volatile var allowInsecure = false
    @Volatile var pollMs = 2200L
    @Volatile var startService = true

    fun init(application: Application) {
        if (::app.isInitialized) return
        app = application; prefs = AppPrefs(application); logs = SessionLogs(application)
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
        prefs.lastCode?.let { connect(it) }
    }

    fun reconnect() { prefs.lastCode?.let { connect(it) } }

    fun forgetSaved() { prefs.lastCode = null; prefs.sessionActive = false }

    fun connect(raw: String, deepLink: Boolean = false) {
        val next = runCatching { Protocol.parse(raw) }.getOrElse { fail(ConnectIssue.Invalid, deep = deepLink); return }
        if (!next.url.startsWith("https://") && !allowInsecure) { fail(ConnectIssue.Insecure, deep = deepLink); return }
        loop?.cancel(); logJob?.cancel()
        _state.value = SessionState(phase = Phase.Connecting, pairing = next, fromDeepLink = deepLink)
        loop = scope.launch {
            val first = try { handshake(next) } catch (e: CancellationException) { throw e } catch (e: ApiFailure) {
                val kind = when (e.message) { WRONG -> ConnectIssue.WrongSession; APP_OLD -> ConnectIssue.AppOutdated; NB_OLD -> ConnectIssue.NotebookOutdated; else -> issueFor(e) }
                fail(kind, e.message, deepLink); return@launch
            }
            prefs.lastCode = raw; prefs.sessionActive = true
            _state.update { it.copy(phase = Phase.Connected, health = first, lastOkMs = System.currentTimeMillis(), reachable = true, failures = 0) }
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
            collectSession(pair, logs) { batch ->
                val line = batch.lastOrNull { it.kind != "heartbeat" && it.kind != "ping" }?.message
                val beat = batch.lastOrNull { it.kind == "heartbeat" }
                _state.update { s -> s.copy(latestLine = line ?: s.latestLine, beat = beat?.let { Beat(it.sinceOutputS, it.gpuUtil, System.currentTimeMillis()) } ?: s.beat) }
                _logTick.value = batch.maxOf { it.seq }
            }
        }
    }

    private suspend fun poll(pair: Pairing) {
        var failures = 0; var deadStreak = 0
        while (scope.isActive) {
            try {
                val h = Health.parse(Api.call(pair, "/health"))
                if (h.sessionId != pair.id) throw ApiFailure(WRONG)
                val cur = _state.value
                val setup = if (h.setupState != "done" || cur.setup?.state != "done") runCatching { SetupStatus.parse(Api.call(pair, "/setup/status")) }.getOrNull() ?: cur.setup else cur.setup
                val jobs = runCatching { Api.call(pair, "/jobs").a("jobs").map(Job::parse) }.getOrNull() ?: cur.jobs
                val canPause = cur.canPause ?: runCatching { Api.call(pair, "/capabilities").optJSONObject("features")?.optBoolean("pause", false) }.getOrNull()
                val finished = cur.activeJob?.id?.let { id -> jobs?.firstOrNull { it.id == id && it.state == "completed" }?.id } ?: cur.finishedJobId
                failures = 0; deadStreak = 0
                _state.update { it.copy(health = h, setup = setup, jobs = jobs, reachable = true, failures = 0, lastOkMs = System.currentTimeMillis(), finishedJobId = finished, canPause = canPause) }
            } catch (e: CancellationException) { throw e } catch (e: ApiFailure) {
                failures++
                deadStreak = if (e.http != null && e.http in DEAD_HTTP) deadStreak + 1 else 0
                val dead = e.message == WRONG || deadStreak >= 4 || failures >= 20
                _state.update { it.copy(reachable = false, failures = failures) }
                if (dead) { end(); return }
            }
            withTimeoutOrNull(pollMs) { kicks.receive() }
        }
    }

    private fun end() {
        loop?.cancel(); logJob?.cancel(); prefs.sessionActive = false
        _state.update { it.copy(phase = Phase.Ended, reachable = false, reconnecting = false, reconnectFailed = false) }
    }

    /** Up to three quiet attempts to reach the same Colab session again. */
    fun tryReconnect() {
        val pair = _state.value.pairing ?: prefs.lastCode?.let { runCatching { Protocol.parse(it) }.getOrNull() } ?: return
        val raw = prefs.lastCode
        _state.update { it.copy(reconnecting = true, reconnectFailed = false) }
        scope.launch {
            repeat(3) { attempt ->
                try {
                    handshake(pair)
                    if (raw != null) connect(raw) else _state.update { it.copy(reconnecting = false, reconnectFailed = true) }
                    return@launch
                } catch (e: CancellationException) { throw e } catch (_: ApiFailure) { if (attempt < 2) delay(1500) }
            }
            _state.update { it.copy(reconnecting = false, reconnectFailed = true) }
        }
    }

    fun ackFinished() { _state.update { it.copy(finishedJobId = null) } }

    fun disconnect(stopColab: Boolean = false) {
        val pair = _state.value.pairing
        loop?.cancel(); logJob?.cancel(); prefs.sessionActive = false
        if (stopColab && pair != null) scope.launch { runCatching { Api.call(pair, "/shutdown", "POST") } }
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
