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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Persistent session notification. Runs from the moment a Colab session is connected until it is disconnected or dies,
 * so Android keeps the process alive. specialUse FGS has no 6 h timeout (the app is sideloaded); see docs/FINDINGS.md.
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
        ensureChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_REPOST -> {
                // Android 14+ can dismiss an ongoing tile without stopping the service.
                // A late or stale delete intent must never restore a stopped session.
                val s = SessionRepository.state.value
                if (foreground && SessionRepository.prefs.sessionActive && s.pairing != null &&
                    (s.phase == Phase.Connected || s.phase == Phase.Connecting)) {
                    enterForeground(build(NotificationModel.from(s.snapshot())))
                    return START_STICKY
                }
                if (!foreground) stopSelf(startId)
                return START_NOT_STICKY
            }
            ACTION_DISCONNECT -> { SessionRepository.disconnect(); shutDown(); return START_NOT_STICKY }
            ACTION_CANCEL -> {
                val s = SessionRepository.state.value
                val pair = s.pairing; val id = s.activeJob?.id
                if (pair != null && id != null) scope.launch { runCatching { Api.call(pair, "/jobs/$id/cancel", "POST") }; SessionRepository.kick() }
            }
        }
        // Process restart (null intent) or first start: make sure the repository is attached to the saved session.
        SessionRepository.restore()
        val first = NotificationModel.from(SessionRepository.state.value.snapshot())
        enterForeground(build(first))
        if (render == null) render = scope.launch { loop() }
        return START_STICKY
    }

    private suspend fun loop() {
        launchTicker()
        SessionRepository.state.collect { s ->
            processAlerts(s)
            when (s.phase) {
                Phase.Connected, Phase.Connecting -> {
                    val model = NotificationModel.from(s.snapshot())
                    if (s.finishedJobId != null) SessionRepository.ackFinished()
                    wakeIf(s.activeJob?.state == "running")
                    manager.notify(ID, build(model))
                }
                Phase.Ended -> shutDown()
                Phase.Disconnected, Phase.None -> if (SessionRepository.prefs.sessionActive.not()) shutDown()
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
            )
        )
        alerts.forEach(::postAlert)
    }

    /** Refreshes "last update Ns ago" while the connection is lost, when no state change would trigger a render. */
    private fun launchTicker() = scope.launch {
        while (isActive) {
            delay(3000)
            val s = SessionRepository.state.value
            if (s.phase == Phase.Connected && !s.reachable) manager.notify(ID, build(NotificationModel.from(s.snapshot())))
        }
    }

    private fun enterForeground(n: Notification) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(ID, n)
            foreground = true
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
        manager.notify(alertNotifId(alert.id), b.build())
    }

    private fun openIntent(): PendingIntent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    private fun targetIntent(target: AlertTarget, code: Int): PendingIntent {
        val i = Intent(this, MainActivity::class.java)
            .putExtra(EXTRA_ALERT_TARGET, target.encode())
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(this, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
    private fun serviceIntent(action: String, code: Int): PendingIntent = PendingIntent.getService(this, code, Intent(this, SessionService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun build(m: NotificationModel): Notification {
        val publicVersion = Notification.Builder(this, m.channel.id).setSmallIcon(R.drawable.ic_stat_brand).setContentTitle(getString(R.string.app_name)).build()
        val b = Notification.Builder(this, m.channel.id).setSmallIcon(R.drawable.ic_stat_brand).setColor(ACCENT)
            .setContentTitle(m.title).setContentText(m.text).setOnlyAlertOnce(true).setOngoing(true).setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setPublicVersion(publicVersion).setContentIntent(openIntent())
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
                NotifAction.Disconnect -> getString(R.string.action_disconnect) to serviceIntent(ACTION_DISCONNECT, 2)
            }
            b.addAction(Notification.Action.Builder(null, label, intent).build())
        }
        return b.build()
    }

    private fun wakeIf(active: Boolean) {
        if (active) {
            val lock = wake ?: getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "motionsalt:job").apply { setReferenceCounted(false); wake = this }
            lock.acquire(15 * 60 * 1000L)
        } else wake?.takeIf { it.isHeld }?.release()
    }

    private fun shutDown() {
        wakeIf(false)
        if (foreground) { stopForeground(STOP_FOREGROUND_REMOVE); foreground = false }
        stopSelf()
    }

    /** Android 15+: a foreground service type may time out; stop cleanly instead of crashing. specialUse has none, kept for safety. */
    override fun onTimeout(startId: Int, fgsType: Int) { shutDown() }

    override fun onDestroy() { scope.cancel(); wakeIf(false); super.onDestroy() }

    companion object {
        const val ID = 410
        const val ID_ALERT_BASE = 420
        const val EXTRA_ALERT_TARGET = "alert_target"
        const val ACTION_CANCEL = "com.motionsalt.upscaler.CANCEL"
        const val ACTION_DISCONNECT = "com.motionsalt.upscaler.DISCONNECT"
        const val ACTION_REPOST = "com.motionsalt.upscaler.REPOST"
        private val ACCENT = Color.parseColor("#1FA39A")
        fun alertNotifId(id: String): Int = ID_ALERT_BASE + (id.hashCode() and 0x0FFF)
        fun ensureChannels(ctx: Context) {
            val mgr = ctx.getSystemService(NotificationManager::class.java)
            mgr.createNotificationChannel(NotificationChannel(NotifChannel.Idle.id, ctx.getString(R.string.chan_idle), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
            mgr.createNotificationChannel(NotificationChannel(NotifChannel.Progress.id, ctx.getString(R.string.chan_progress), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
            mgr.createNotificationChannel(NotificationChannel(NotifChannel.Alert.id, ctx.getString(R.string.chan_alert), NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
            })
            runCatching { mgr.deleteNotificationChannel("session_alert") }
        }
        fun start(ctx: Context) { runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, SessionService::class.java)) } }
        fun stop(ctx: Context) { runCatching { ctx.stopService(Intent(ctx, SessionService::class.java)) } }
    }
}
