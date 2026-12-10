package com.motionsalt.core

data class SessionSnapshot(
    val reachable: Boolean = true,
    val failures: Int = 0,
    val health: Health? = null,
    val setup: SetupStatus? = null,
    val job: Job? = null,
    val latestLine: String? = null,
    val secondsSinceUpdate: Long = 0,
    val finishedJobId: String? = null,
    val colabHostAccountNickname: String? = null,
)

enum class NotifKind { Idle, Setup, JobRunning, Lost, Done }
enum class NotifAction { Open, Cancel, Disconnect, Reopen, OpenColab, StopColab }
enum class NotifChannel(val id: String) { Idle("session_idle"), Progress("session_progress"), Alert("session_events") }

data class NotificationModel(
    val kind: NotifKind, val title: String, val text: String, val bigText: String?, val progress: Int?, val indeterminate: Boolean,
    val channel: NotifChannel, val actions: List<NotifAction>,
) {
    companion object {
        private fun clip(s: String?, n: Int) = (s ?: "").replace('\n', ' ').trim().let { if (it.length <= n) it else it.take(n - 1) + "…" }

        fun from(s: SessionSnapshot): NotificationModel {
            val h = s.health
            if (!s.reachable || s.failures >= 3) {
                return NotificationModel(NotifKind.Lost, "Reconnecting to Colab…", "Your job keeps running · last update ${s.secondsSinceUpdate} s ago", null, null, true,
                    NotifChannel.Progress, listOf(NotifAction.Reopen))
            }
            if (s.finishedJobId != null) {
                return NotificationModel(NotifKind.Done, "Upscale finished", "Tap to view and download your result", null, null, false, NotifChannel.Alert, listOf(NotifAction.Open))
            }
            val job = s.job
            if (job != null && job.active) {
                val pct = job.pct?.toInt()?.coerceIn(0, 100)
                val stage = if (job.stageIndex != null && job.stageTotal != null) "Pass ${job.stageIndex} of ${job.stageTotal}" else (job.stageTitle ?: "Working")
                val parts = buildList {
                    add(stage)
                    job.fps?.let { add("%.1f fps".format(it)) }
                    job.etaS?.let { add("ETA ${etaText(it)}") }
                }
                val jobParts = if (s.colabHostAccountNickname != null) parts + "Colab session active (${s.colabHostAccountNickname})" else parts
                return NotificationModel(NotifKind.JobRunning, if (job.state == "queued") "Waiting in line" else "Upscaling" + (pct?.let { " · $it%" } ?: ""),
                    jobParts.joinToString(" · "), s.latestLine?.let { clip(it, 300) }, pct, pct == null, NotifChannel.Progress,
                    listOf(NotifAction.Open, NotifAction.Cancel, NotifAction.Disconnect))
            }
            if (h != null && h.setupState == "running") {
                val st = s.setup?.running?.title ?: "Setting up"
                val setupText = if (s.colabHostAccountNickname != null) "Colab session active (${s.colabHostAccountNickname}) · ${clip(s.latestLine, 60)}" else clip(s.latestLine, 80)
                return NotificationModel(NotifKind.Setup, "Setting up · $st", setupText, null, h.setupPercent.coerceIn(0, 100), false, NotifChannel.Progress, listOf(NotifAction.Open))
            }
            val colabNick = s.colabHostAccountNickname
            if (h == null && colabNick != null) {
                return NotificationModel(
                    NotifKind.Idle,
                    "Colab session active ($colabNick)",
                    "Running in background · Tap to open Colab",
                    null, null, false,
                    NotifChannel.Idle,
                    listOf(NotifAction.OpenColab, NotifAction.StopColab),
                )
            }
            val gpu = h?.gpu?.name ?: "No GPU"
            val state = when { h == null -> "Connecting"; h.setupState != "done" -> "Setup needed"; h.engineState == "ready" -> "Ready"; else -> "Engine idle" }
            val text = if (colabNick != null) "$gpu · $state · Colab session active ($colabNick)" else "$gpu · $state"
            val actions = if (colabNick != null) listOf(NotifAction.OpenColab, NotifAction.Disconnect) else listOf(NotifAction.Open, NotifAction.Disconnect)
            return NotificationModel(NotifKind.Idle, "Connected to Colab", text, null, null, false, NotifChannel.Idle, actions)
        }

        fun etaText(seconds: Double): String {
            val s = seconds.toInt().coerceAtLeast(0)
            return when { s < 60 -> "$s s"; s < 3600 -> "${(s + 30) / 60} min"; else -> "${s / 3600} h ${(s % 3600) / 60} min" }
        }
    }
}
