package com.motionsalt.upscaler.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.motionsalt.upscaler.ui.theme.Ms
import com.motionsalt.upscaler.ui.theme.MsMono
import java.util.Locale

fun jobStateLabel(state: String): Int = when (state) {
    "queued" -> R.string.jd_state_queued
    "running" -> R.string.jd_state_running
    "paused" -> R.string.jd_state_paused
    "completed" -> R.string.jd_state_completed
    "failed" -> R.string.jd_state_failed
    else -> R.string.jd_state_cancelled
}

fun jobTone(state: String): Tone = when (state) {
    "completed" -> Tone.Success
    "failed" -> Tone.Error
    "paused" -> Tone.Warning
    "running" -> Tone.Info
    else -> Tone.Neutral
}

class JobActionsUi(
    val act: (String, String, (String?) -> Unit) -> Unit,
    val onBack: () -> Unit,
    val onResult: (String) -> Unit,
    val onLogs: () -> Unit,
    val onNewJob: () -> Unit,
)

@Composable
fun JobScreen(s: SessionState, id: String, u: JobActionsUi) {
    val job = s.jobs?.firstOrNull { it.id == id }
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().background(cs.background)) {
        AppTopBar(
            stringResource(R.string.jd_title),
            onBack = u.onBack,
            actions = {
                if (job != null && job.active) {
                    LivenessChip(Liveness.from(job.watchdog, s.reachable), job.sinceOutputS?.toInt())
                }
            },
        )
        CenteredColumn {
            when {
                s.jobs == null -> Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) { SkeletonCard(lines = 3); SkeletonCard(lines = 2) }

                job == null -> StateBlock(
                    MsIcons.Movie,
                    stringResource(R.string.jd_missing_title),
                    stringResource(R.string.jd_missing_body),
                    illustration = IllustrationKind.FilmStrip,
                    primary = stringResource(R.string.jd_new_job) to u.onNewJob,
                )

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
    val cs = MaterialTheme.colorScheme
    val mc = Ms.colors
    val run: (String) -> Unit = { action ->
        busy = action
        error = null
        u.act(job.id, action) { msg -> busy = null; error = msg }
    }
    LaunchedEffect(job.state) { busy = null }

    val ringColor = when (job.state) {
        "completed" -> mc.success
        "failed" -> cs.error
        "paused" -> mc.warning
        else -> cs.primary
    }
    val glowColor = when (job.state) {
        "completed" -> mc.success.copy(alpha = 0.22f)
        "failed" -> cs.error.copy(alpha = 0.22f)
        "paused" -> mc.warning.copy(alpha = 0.18f)
        else -> mc.heroGlow
    }

    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        HeroCard(Modifier.testTag("job_hero"), glowColor = glowColor) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusPill(
                        stringResource(jobStateLabel(job.state)),
                        jobTone(job.state),
                        live = job.state == "running",
                    )
                    Text(
                        stringResource(jobStateLabel(job.state)),
                        style = MaterialTheme.typography.headlineSmall,
                        color = cs.onSurface,
                    )
                    val sub = when {
                        job.state == "queued" && job.queuePosition != null ->
                            stringResource(R.string.jd_queue_pos, job.queuePosition!! + 1)
                        job.stageIndex != null && job.stageTotal != null ->
                            stringResource(R.string.jd_stage_of, job.stageIndex!!, job.stageTotal!!) + (job.stageTitle?.let { " · $it" } ?: "")
                        else -> job.stageTitle
                    }
                    if (sub != null) {
                        Text(sub, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                    }
                    if (job.state == "completed") Text(stringResource(R.string.jd_done_body), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    if (job.state == "cancelled") Text(stringResource(R.string.jd_cancelled_body), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }

                when {
                    job.active -> {
                        val pct = job.pct?.toFloat()?.coerceIn(0f, 100f)
                        MsRingProgress(pct?.let { it / 100f }, size = 104.dp, strokeWidth = 8.dp, color = ringColor) {
                            if (pct != null) {
                                AnimatedNumber(
                                    pct,
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = cs.onSurface,
                                    formatter = { "${it.toInt()}%" },
                                )
                            } else {
                                MsLoading(size = 36.dp)
                            }
                        }
                    }
                    job.state == "completed" -> MsRingProgress(1f, size = 84.dp, strokeWidth = 6.dp, color = mc.success) {
                        Icon(Icons.Rounded.CheckCircle, null, Modifier.size(36.dp), tint = mc.success)
                    }
                    job.state == "failed" -> MsRingProgress(1f, size = 84.dp, strokeWidth = 6.dp, color = cs.error) {
                        Icon(MsIcons.Error, null, Modifier.size(34.dp), tint = cs.error)
                    }
                }
            }

            if (job.active) {
                MsProgress(
                    if (job.state == "queued") null else job.pct?.let { (it / 100).toFloat() },
                    paused = job.state == "paused",
                    color = ringColor,
                )
            }
        }

        if (job.state == "failed") InfoRow(job.error ?: stringResource(R.string.jd_failed_title), icon = MsIcons.Error, tone = Tone.Error)
        error?.let { InfoRow(stringResource(R.string.jd_action_failed, it), icon = MsIcons.Error, tone = Tone.Error) }

        if (job.active) {
            Text(
                Liveness.sentence(job.watchdog, job.sinceOutputS),
                Modifier.padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            SectionHeader("LIVE TELEMETRY")
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val tile = Modifier.widthIn(min = 114.dp)
                StatTile(MsIcons.Bolt, job.fps?.let { stringResource(R.string.jd_fps, "%.1f".format(Locale.US, it)) } ?: "–", stringResource(R.string.jd_tile_speed), tile)
                StatTile(MsIcons.Timer, Fmt.eta(job.etaS) ?: "–", stringResource(R.string.jd_tile_left), tile)
                StatTile(MsIcons.History, job.elapsedS?.let { Fmt.duration(it) } ?: "–", stringResource(R.string.jd_tile_elapsed), tile)
                StatTile(MsIcons.Bolt, (s.beat?.gpuUtil ?: s.health?.gpu?.util)?.let { "$it%" } ?: "–", stringResource(R.string.tile_gpu), tile)
                StatTile(
                    MsIcons.Movie,
                    if (job.frame != null && job.frames != null) stringResource(R.string.jd_frames_of, job.frame.toString(), job.frames.toString()) else "–",
                    stringResource(R.string.jd_tile_frames),
                    tile,
                )
            }
            s.latestLine?.let { line ->
                MsCard(padding = 14.dp) {
                    SectionHeader(stringResource(R.string.jd_latest))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(mc.consoleBg)
                            .border(1.dp, mc.cardBorder, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Text(line, style = MsMono, maxLines = 3, color = cs.onSurfaceVariant)
                    }
                }
            }
        }

        job.speed?.let { SpeedCard(it) }

        if (job.stages.isNotEmpty()) {
            SectionHeader("STAGES")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                job.stages.forEach { st ->
                    StepperRow(st.title, st.state, st.tookS?.let { Fmt.duration(it) }, st.pct.toInt())
                }
            }
        }

        when {
            job.active -> {
                if (job.state != "queued" && (s.canPause == true || job.state == "paused")) {
                    MsButton(
                        stringResource(if (job.state == "paused") R.string.jd_resume else R.string.jd_pause),
                        { run(if (job.state == "paused") "resume" else "pause") },
                        Modifier.fillMaxWidth().testTag("pause_resume"),
                        BtnStyle.Tonal,
                        MsIcons.Pause,
                        loading = busy == "pause" || busy == "resume",
                        loadingText = stringResource(R.string.jd_working),
                    )
                }
                MsButton(
                    stringResource(R.string.jd_cancel),
                    { confirmCancel = true },
                    Modifier.fillMaxWidth().testTag("cancel_job"),
                    BtnStyle.Outlined,
                    MsIcons.Stop,
                    loading = busy == "cancel",
                    loadingText = stringResource(R.string.jd_working),
                    danger = true,
                )
            }
            job.state == "completed" -> MsButton(
                stringResource(R.string.jd_open_result),
                { u.onResult(job.id) },
                Modifier.fillMaxWidth().testTag("open_result"),
                icon = MsIcons.Movie,
                large = true,
            )
            else -> MsButton(stringResource(R.string.jd_new_job), u.onNewJob, Modifier.fillMaxWidth(), large = true)
        }
        MsButton(stringResource(R.string.jd_view_logs), u.onLogs, Modifier.fillMaxWidth(), BtnStyle.Text, MsIcons.Terminal)
        Spacer(Modifier.height(16.dp))
    }

    if (confirmCancel) {
        MsSheet({ confirmCancel = false }, stringResource(R.string.jd_cancel_title), stringResource(R.string.jd_cancel_body)) {
            MsButton(
                stringResource(R.string.jd_cancel_confirm),
                { confirmCancel = false; run("cancel") },
                Modifier.fillMaxWidth(),
                danger = true,
                large = true,
            )
            MsButton(stringResource(R.string.jd_keep), { confirmCancel = false }, Modifier.fillMaxWidth(), BtnStyle.Text)
        }
    }
}
