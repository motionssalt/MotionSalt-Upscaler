package com.motionsalt.upscaler

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.motionsalt.core.Alert
import com.motionsalt.core.AlertInput
import com.motionsalt.core.AlertKind
import com.motionsalt.core.AlertPlanner
import com.motionsalt.core.AlertTarget
import com.motionsalt.core.NotifAction
import com.motionsalt.core.NotifChannel
import com.motionsalt.core.NotificationModel
import com.motionsalt.core.NotifyLedger
import com.motionsalt.upscaler.colab.ColabHostManager
import com.motionsalt.upscaler.colab.ColabHostState
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.ui.endedBody
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps the user-started Colab session connected and posts live progress, Colab Host keep-alive,
 * and milestone alerts. Runs as foregroundServiceType="specialUse" so Android keeps the process alive.
 */
class SessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var render: Job? = null
    private var wake: PowerManager.WakeLock? = null
    private var foreground = false
    private val manager get() = getSystemService(NotificationManager::class.java)
    private val ledger by lazy { NotifyLedger(SessionRepository.prefs.notifyLedger) { SessionRepository.prefs.notifyLedger = it } }
    private val planner by lazy { AlertPlanner(ledger) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        SessionRepository.init(application)
        ColabHostManager.init(application)
        ensureChannels(this)
        Log.i(TAG, "onCreate")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_REPOST -> {
                val s = SessionRepository.state.value
                val ch = ColabHostManager.state.value
                val repoActive = SessionRepository.prefs.sessionActive && s.pairing != null &&
                    (s.phase == Phase.Connected || s.phase == Phase.Connecting)
                if (foreground && (repoActive || ch.isSessionActive)) {
                    enterForeground(build(NotificationModel.from(snapshotWithColab(s, ch))))
                    return START_STICKY
                }
                if (!foreground) stopSelf(startId)
                return START_NOT_STICKY
            }
            ACTION_DISCONNECT -> {
                SessionRepository.disconnect()
                if (!ColabHostManager.state.value.isSessionActive) {
                    shutDown()
                    return START_NOT_STICKY
                }
            }
            ACTION_STOP_COLAB -> {
                ColabHostManager.stopColabSession()
                val s = SessionRepository.state.value
                if (!SessionRepository.prefs.sessionActive && (s.phase == Phase.None || s.phase == Phase.Disconnected || s.phase == Phase.Ended)) {
                    shutDown()
                    return START_NOT_STICKY
                }
            }
            ACTION_CANCEL -> {
                val s = SessionRepository.state.value
                val pair = s.pairing
                val id = s.activeJob?.id
                if (pair != null && id != null) {
                    scope.launch {
                        runCatching { Api.call(pair, "/jobs/$id/cancel", "POST") }
                        SessionRepository.kick()
                    }
                }
            }
        }

        SessionRepository.restore()
        val s = SessionRepository.state.value
        val ch = ColabHostManager.state.value
        val first = NotificationModel.from(snapshotWithColab(s, ch))
        Log.i(TAG, "onStartCommand action=${intent?.action} colabActive=${ch.isSessionActive} phase=${s.phase} notifEnabled=${manager.areNotificationsEnabled()}")
        enterForeground(build(first))
        if (render == null) render = scope.launch { loop() }
        return START_STICKY
    }

    private fun snapshotWithColab(s: SessionState, ch: ColabHostState) = s.snapshot().copy(
        colabHostAccountNickname = if (ch.isSessionActive) ch.activeAccount?.nickname else null,
    )

    private suspend fun loop() {
        launchTicker()
        combine(SessionRepository.state, ColabHostManager.state) { s, ch -> s to ch }.collect { (s, ch) ->
            processAlerts(s)
            if (ch.isSessionActive || s.phase == Phase.Connected || s.phase == Phase.Connecting) {
                val model = NotificationModel.from(snapshotWithColab(s, ch))
                if (s.finishedJobId != null) SessionRepository.ackFinished()
                wakeIf(s.activeJob?.state == "running")
                val n = build(model)
                if (!foreground) {
                    enterForeground(n)
                } else {
                    Log.i(TAG, "notify id=$ID title=${model.title}")
                    manager.notify(ID, n)
                }
            } else {
                when (s.phase) {
                    Phase.Ended -> shutDown()
                    Phase.Disconnected, Phase.None -> if (SessionRepository.prefs.sessionActive.not()) shutDown()
                }
            }
        }
    }

    internal fun processAlerts(s: SessionState, nowMs: Long = System.currentTimeMillis()) {
        val sid = s.pairing?.id ?: return
        val endedText = if (s.phase == Phase.Ended) s.loss?.text ?: endedBody(s, getString(R.string.notif_ended_text)) else null
        val alerts = planner.plan(
            AlertInput(
                sessionId = sid,
                connected = s.phase == Phase.Connected,
                ended = s.phase == Phase.Ended,
                endedText = endedText,
                reachable = s.reachable,
                failures = s.failures,
                setupState = s.health?.setupState,
                jobs = s.jobs,
                nowMs = nowMs,
            ),
        )
        alerts.forEach(::postAlert)
    }

    private fun launchTicker() = scope.launch {
        while (isActive) {
            delay(3000)
            val s = SessionRepository.state.value
            val ch = ColabHostManager.state.value
            if (s.phase == Phase.Connected && !s.reachable) {
                manager.notify(ID, build(NotificationModel.from(snapshotWithColab(s, ch))))
            }
        }
    }

    private fun enterForeground(n: Notification) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(ID, n)
            foreground = true
            Log.i(TAG, "enterForeground ok id=$ID title=${n.extras.getString(Notification.EXTRA_TITLE)}")
        }.onFailure { t ->
            Log.e(TAG, "enterForeground failed: ${t.javaClass.simpleName}: ${t.message}", t)
        }
    }

    internal fun postAlert(alert: Alert) {
        val b = Notification.Builder(this, NotifChannel.Alert.id)
            .setSmallIcon(R.drawable.ic_stat_brand)
            .setColor(ACCENT)
            .setContentTitle(alert.title)
            .setContentText(alert.text)
            .setStyle(Notification.BigTextStyle().bigText(alert.text))
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .setContentIntent(targetIntent(alert.target, alert.id.hashCode()))
        if (alert.kind == AlertKind.JobDone && alert.jobId != null) {
            val dl = Intent(this, Downloads::class.java).putExtra("job", alert.jobId)
            val code = ("dl:" + alert.id).hashCode()
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val pi = if (Build.VERSION.SDK_INT >= 26) PendingIntent.getForegroundService(this, code, dl, flags)
            else PendingIntent.getService(this, code, dl, flags)
            b.addAction(Notification.Action.Builder(null, getString(R.string.action_download), pi).build())
        }
        if (alert.kind == AlertKind.ColabDisconnected) {
            b.addAction(
                Notification.Action.Builder(
                    null,
                    getString(R.string.open_colab),
                    targetIntent(AlertTarget.ColabHost, ("open_colab:" + alert.id).hashCode()),
                ).build(),
            )
        }
        manager.notify(alertNotifId(alert.id), b.build())
    }

    private fun openIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun targetIntent(target: AlertTarget, code: Int): PendingIntent {
        val i = Intent(this, MainActivity::class.java)
            .putExtra(EXTRA_ALERT_TARGET, target.encode())
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(this, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun serviceIntent(action: String, code: Int): PendingIntent = PendingIntent.getService(
        this,
        code,
        Intent(this, SessionService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun build(m: NotificationModel): Notification {
        val publicVersion = Notification.Builder(this, m.channel.id)
            .setSmallIcon(R.drawable.ic_stat_brand)
            .setContentTitle(getString(R.string.app_name))
            .build()
        val b = Notification.Builder(this, m.channel.id)
            .setSmallIcon(R.drawable.ic_stat_brand)
            .setColor(ACCENT)
            .setContentTitle(m.title)
            .setContentText(m.text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .setContentIntent(openIntent())
            .setCategory(if (m.progress != null || m.indeterminate) Notification.CATEGORY_PROGRESS else Notification.CATEGORY_SERVICE)
        if (Build.VERSION.SDK_INT >= 34) b.setDeleteIntent(serviceIntent(ACTION_REPOST, 9))
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (m.bigText != null) b.setStyle(Notification.BigTextStyle().bigText(m.bigText))
        if (m.progress != null) b.setProgress(100, m.progress!!, false) else if (m.indeterminate) b.setProgress(0, 0, true)
        for (a in m.actions) {
            val (label, intent) = when (a) {
                NotifAction.Open -> getString(R.string.action_open) to openIntent()
                NotifAction.Reopen -> getString(R.string.action_reopen) to openIntent()
                NotifAction.Cancel -> getString(R.string.action_cancel_job) to serviceIntent(ACTION_CANCEL, 1)
                NotifAction.Disconnect -> getString(R.string.colab_stop_short) to targetIntent(AlertTarget.ConfirmStop, 2)
                NotifAction.OpenColab -> getString(R.string.open_colab) to targetIntent(AlertTarget.ColabHost, 3)
                NotifAction.StopColab -> getString(R.string.colab_stop_short) to targetIntent(AlertTarget.ConfirmStop, 4)
            }
            b.addAction(Notification.Action.Builder(null, label, intent).build())
        }
        return b.build()
    }

    private fun wakeIf(active: Boolean) {
        if (active) {
            val lock = wake ?: getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "motionsalt:job").apply {
                setReferenceCounted(false)
                wake = this
            }
            lock.acquire(15 * 60 * 1000L)
        } else {
            wake?.takeIf { it.isHeld }?.release()
        }
    }

    private fun shutDown() {
        Log.i(TAG, "shutDown foreground=$foreground")
        wakeIf(false)
        if (foreground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            foreground = false
        }
        runCatching { manager.cancel(ID) }
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        shutDown()
    }

    override fun onDestroy() {
        Log.i(TAG, "onDestroy")
        render?.cancel()
        render = null
        foreground = false
        scope.cancel()
        wakeIf(false)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "SessionService"
        const val ID = 410
        const val ID_ALERT_BASE = 420
        const val ID_COLAB_DISCONNECT_ALERT = 499
        const val EXTRA_ALERT_TARGET = "alert_target"
        const val ACTION_CANCEL = "com.motionsalt.upscaler.CANCEL"
        const val ACTION_DISCONNECT = "com.motionsalt.upscaler.DISCONNECT"
        const val ACTION_STOP_COLAB = "com.motionsalt.upscaler.STOP_COLAB"
        const val ACTION_REPOST = "com.motionsalt.upscaler.REPOST"
        private val ACCENT = Color.parseColor("#1FA39A")

        fun alertNotifId(id: String): Int = ID_ALERT_BASE + (id.hashCode() and 0x0FFF)

        fun ensureChannels(ctx: Context) {
            val mgr = ctx.getSystemService(NotificationManager::class.java)
            mgr.createNotificationChannel(
                NotificationChannel(NotifChannel.Idle.id, ctx.getString(R.string.chan_idle), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                },
            )
            mgr.createNotificationChannel(
                NotificationChannel(NotifChannel.Progress.id, ctx.getString(R.string.chan_progress), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                },
            )
            mgr.createNotificationChannel(
                NotificationChannel(NotifChannel.Alert.id, ctx.getString(R.string.chan_alert), NotificationManager.IMPORTANCE_HIGH).apply {
                    enableVibration(true)
                },
            )
            runCatching { mgr.deleteNotificationChannel("session_alert") }
        }

        fun postColabDisconnectAlert(ctx: Context, reason: String, accountNickname: String?) {
            ensureChannels(ctx)
            val mgr = ctx.getSystemService(NotificationManager::class.java)
            val title = if (accountNickname.isNullOrBlank()) {
                ctx.getString(R.string.colab_disconnected_notif_title)
            } else {
                ctx.getString(R.string.colab_disconnected_notif_title_acct, accountNickname)
            }
            val openColabIntent = PendingIntent.getActivity(
                ctx,
                ID_COLAB_DISCONNECT_ALERT,
                Intent(ctx, MainActivity::class.java)
                    .putExtra(EXTRA_ALERT_TARGET, AlertTarget.ColabHost.encode())
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val b = Notification.Builder(ctx, NotifChannel.Alert.id)
                .setSmallIcon(R.drawable.ic_stat_brand)
                .setColor(ACCENT)
                .setContentTitle(title)
                .setContentText(reason)
                .setStyle(Notification.BigTextStyle().bigText(reason))
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .setContentIntent(openColabIntent)
                .addAction(Notification.Action.Builder(null, ctx.getString(R.string.open_colab), openColabIntent).build())
            mgr.notify(ID_COLAB_DISCONNECT_ALERT, b.build())
        }

        fun start(ctx: Context) {
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, SessionService::class.java)) }
                .onFailure { t -> Log.e(TAG, "startForegroundService failed: ${t.javaClass.simpleName}: ${t.message}", t) }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.stopService(Intent(ctx, SessionService::class.java)) }
        }

        fun stopAndClearAll(ctx: Context) {
            stop(ctx)
            runCatching {
                val mgr = ctx.getSystemService(NotificationManager::class.java)
                mgr.cancel(ID)
                mgr.cancel(ID_COLAB_DISCONNECT_ALERT)
                mgr.cancelAll()
            }
        }
    }
}
