package com.motionsalt.upscaler.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.motionsalt.core.Job
import com.motionsalt.core.Liveness
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.ui.components.*

fun jobStateLabel(state: String): Int = when (state) {
    "queued" -> R.string.jd_state_queued; "running" -> R.string.jd_state_running; "paused" -> R.string.jd_state_paused
    "completed" -> R.string.jd_state_completed; "failed" -> R.string.jd_state_failed; else -> R.string.jd_state_cancelled
}

fun jobTone(state: String): Tone = when (state) { "completed" -> Tone.Success; "failed" -> Tone.Error; "paused" -> Tone.Warning; "running" -> Tone.Info; else -> Tone.Neutral }

class JobActionsUi(val act: (String, String, (String?) -> Unit) -> Unit, val onBack: () -> Unit, val onResult: (String) -> Unit, val onLogs: () -> Unit, val onNewJob: () -> Unit)

@Composable
fun JobScreen(s: SessionState, id: String, u: JobActionsUi) {
    val job = s.jobs?.firstOrNull { it.id == id }
    Column(Modifier.fillMaxSize()) {
        AppTopBar(stringResource(R.string.jd_title), onBack = u.onBack, actions = {
            if (job != null && job.active) LivenessChip(Liveness.from(job.watchdog, s.reachable), job.sinceOutputS?.toInt())
        })
        CenteredColumn {
            when {
                s.jobs == null -> Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { SkeletonCard(lines = 3); SkeletonCard(lines = 2) }
                job == null -> StateBlock(MsIcons.Movie, stringResource(R.string.jd_missing_title), stringResource(R.string.jd_missing_body), primary = stringResource(R.string.jd_new_job) to u.onNewJob)
                else -> JobBody(s, job, u)
            }
        }
    }
}

@Composable
private fun JobBody(s: SessionState, job: Job, u: JobActionsUi) {
    var busy by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmCancel by remember { mutableStateOf(false) }
    val run: (String) -> Unit = { action -> busy = action; error = null; u.act(job.id, action) { msg -> busy = null; error = msg } }
    LaunchedEffect(job.state) { busy = null }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HeroCard(Modifier.testTag("job_hero")) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(jobStateLabel(job.state)), Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                if (job.state == "running") MsLoading(size = 40.dp)
            }
            if (job.active) {
                val pct = job.pct
                Text(if (pct != null) "${pct.toInt()}%" else "…", style = MaterialTheme.typography.displayMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                MsProgress(if (job.state == "queued") null else pct?.let { (it / 100).toFloat() }, paused = job.state == "paused")
                val sub = when {
                    job.state == "queued" && job.queuePosition != null -> stringResource(R.string.jd_queue_pos, job.queuePosition!! + 1)
                    job.stageIndex != null && job.stageTotal != null -> stringResource(R.string.jd_stage_of, job.stageIndex!!, job.stageTotal!!) + (job.stageTitle?.let { " · $it" } ?: "")
                    else -> job.stageTitle
                }
                if (sub != null) Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
            if (job.state == "completed") Text(stringResource(R.string.jd_done_body), color = MaterialTheme.colorScheme.onPrimaryContainer)
            if (job.state == "cancelled") Text(stringResource(R.string.jd_cancelled_body), color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
        if (job.state == "failed") InfoRow(job.error ?: stringResource(R.string.jd_failed_title), icon = MsIcons.Error, tone = Tone.Error)
        error?.let { InfoRow(stringResource(R.string.jd_action_failed, it), icon = MsIcons.Error, tone = Tone.Error) }
        if (job.active) {
            Text(Liveness.sentence(job.watchdog, job.sinceOutputS), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val tile = Modifier.widthIn(min = 112.dp)
                StatTile(MsIcons.Bolt, job.fps?.let { stringResource(R.string.jd_fps, "%.1f".format(java.util.Locale.US, it)) } ?: "–", stringResource(R.string.jd_tile_speed), tile)
                StatTile(MsIcons.Timer, Fmt.eta(job.etaS) ?: "–", stringResource(R.string.jd_tile_left), tile)
                StatTile(MsIcons.History, job.elapsedS?.let { Fmt.duration(it) } ?: "–", stringResource(R.string.jd_tile_elapsed), tile)
                StatTile(MsIcons.Bolt, (s.beat?.gpuUtil ?: s.health?.gpu?.util)?.let { "$it%" } ?: "–", stringResource(R.string.tile_gpu), tile)
                StatTile(MsIcons.Movie, if (job.frame != null && job.frames != null) stringResource(R.string.jd_frames_of, job.frame.toString(), job.frames.toString()) else "–", stringResource(R.string.jd_tile_frames), tile)
            }
            s.latestLine?.let { line ->
                MsCard(padding = 14.dp) {
                    Text(stringResource(R.string.jd_latest), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(line, style = com.motionsalt.upscaler.ui.theme.MsMono, maxLines = 3)
                }
            }
        }
        job.speed?.let { SpeedCard(it) }
        if (job.stages.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            job.stages.forEach { st -> StepperRow(st.title, st.state, st.tookS?.let { Fmt.duration(it) }, st.pct.toInt()) }
        }
        when {
            job.active -> {
                if (job.state != "queued" && (s.canPause == true || job.state == "paused")) MsButton(
                    stringResource(if (job.state == "paused") R.string.jd_resume else R.string.jd_pause), { run(if (job.state == "paused") "resume" else "pause") },
                    Modifier.fillMaxWidth().testTag("pause_resume"), BtnStyle.Tonal, MsIcons.Pause, loading = busy == "pause" || busy == "resume", loadingText = stringResource(R.string.jd_working),
                )
                MsButton(stringResource(R.string.jd_cancel), { confirmCancel = true }, Modifier.fillMaxWidth().testTag("cancel_job"), BtnStyle.Outlined, MsIcons.Stop, loading = busy == "cancel", loadingText = stringResource(R.string.jd_working), danger = true)
            }
            job.state == "completed" -> MsButton(stringResource(R.string.jd_open_result), { u.onResult(job.id) }, Modifier.fillMaxWidth().testTag("open_result"), icon = MsIcons.Movie, large = true)
            else -> MsButton(stringResource(R.string.jd_new_job), u.onNewJob, Modifier.fillMaxWidth(), large = true)
        }
        MsButton(stringResource(R.string.jd_view_logs), u.onLogs, Modifier.fillMaxWidth(), BtnStyle.Text, MsIcons.Terminal)
        Spacer(Modifier.height(16.dp))
    }
    if (confirmCancel) MsSheet({ confirmCancel = false }, stringResource(R.string.jd_cancel_title), stringResource(R.string.jd_cancel_body)) {
        MsButton(stringResource(R.string.jd_cancel_confirm), { confirmCancel = false; run("cancel") }, Modifier.fillMaxWidth(), danger = true, large = true)
        MsButton(stringResource(R.string.jd_keep), { confirmCancel = false }, Modifier.fillMaxWidth(), BtnStyle.Text)
    }
}

