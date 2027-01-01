package com.motionsalt.upscaler.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.motionsalt.core.Liveness
import com.motionsalt.core.SetupStatus
import com.motionsalt.core.SetupStep
import com.motionsalt.upscaler.Api
import com.motionsalt.upscaler.ApiFailure
import com.motionsalt.upscaler.LogFilter
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.ui.components.*
import com.motionsalt.upscaler.ui.theme.Ms
import com.motionsalt.upscaler.ui.theme.MsMono
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** What the hero shows, derived purely from the status so it can be unit tested and screenshotted. */
data class SetupHero(
    val percent: Int,
    val titleRes: Int,
    val stepIndex: Int,
    val stepCount: Int,
    val stepTitle: String?,
    val done: Boolean,
    val failed: Boolean,
)

fun setupHero(st: SetupStatus?): SetupHero {
    if (st == null) return SetupHero(0, R.string.setup_hero_idle, 0, 0, null, false, false)
    val done = st.state == "done"
    val failed = st.state == "failed" || st.failed != null
    val current = st.running ?: st.failed
    val idx = if (done) st.steps.size else (st.doneCount + 1).coerceAtMost(st.steps.size.coerceAtLeast(1))
    return SetupHero(
        percent = if (done) 100 else st.percent.coerceIn(0, 100),
        titleRes = when {
            done -> R.string.setup_hero_done
            failed -> R.string.setup_hero_failed
            st.state == "running" -> R.string.setup_hero_running
            else -> R.string.setup_hero_idle
        },
        stepIndex = idx,
        stepCount = st.steps.size,
        stepTitle = current?.title,
        done = done,
        failed = failed,
    )
}

@Composable
fun SetupScreen(
    s: SessionState,
    onBack: () -> Unit,
    onOpenLogs: () -> Unit,
    onNewJob: () -> Unit,
) {
    val st = s.setup
    val hero = setupHero(st)
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptics()
    val pair = s.pairing
    val cs = MaterialTheme.colorScheme
    val mc = Ms.colors
    var busy by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var peek by remember { mutableStateOf<List<String>>(emptyList()) }
    val tick by SessionRepository.logTick.collectAsState()

    LaunchedEffect(pair?.id, tick) {
        if (pair != null) {
            peek = withContext(Dispatchers.IO) {
                SessionRepository.logs.page(pair.id, LogFilter(), limit = 3).map { it.message }
            }
        }
    }

    fun act(key: String, path: String, body: JSONObject = JSONObject()) {
        val p = pair ?: return
        busy = key
        problem = null
        scope.launch {
            try {
                Api.call(p, path, "POST", body)
                SessionRepository.kick()
            } catch (e: ApiFailure) {
                problem = e.message
                haptic(HapticFeedbackType.Reject)
            } finally {
                busy = null
            }
        }
    }

    val idle = st == null || st.state == "idle"
    val ringColor = when {
        hero.failed -> cs.error
        hero.done -> mc.success
        else -> cs.primary
    }
    val glowColor = when {
        hero.failed -> cs.error.copy(alpha = 0.22f)
        hero.done -> mc.success.copy(alpha = 0.20f)
        else -> mc.heroGlow
    }

    Column(Modifier.fillMaxSize().background(cs.background)) {
        AppTopBar(stringResource(R.string.setup_title), onBack = onBack)
        CenteredColumn {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HeroCard(glowColor = glowColor) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            SectionHeader(
                                when {
                                    hero.stepCount > 0 && !hero.done -> "STEP ${hero.stepIndex} OF ${hero.stepCount}"
                                    hero.done -> "COMPLETE"
                                    hero.failed -> "NEEDS ATTENTION"
                                    else -> "GPU ENVIRONMENT"
                                },
                            )
                            Text(
                                stringResource(hero.titleRes),
                                style = MaterialTheme.typography.titleLarge,
                                color = cs.onSurface,
                            )
                            if (hero.stepCount > 0 && !hero.done) {
                                Text(
                                    stringResource(R.string.setup_step_of, hero.stepIndex, hero.stepCount, hero.stepTitle.orEmpty()),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                            LivenessChip(Liveness.from(s.health?.watchdog, s.reachable), s.beat?.sinceOutputS?.toInt())
                        }
                        MsRingProgress(hero.percent / 100f, size = 96.dp, strokeWidth = 7.dp, color = ringColor) {
                            AnimatedNumber(
                                hero.percent.toFloat(),
                                style = MaterialTheme.typography.headlineSmall,
                                color = cs.onSurface,
                                formatter = { "${it.toInt()}%" },
                            )
                        }
                    }

                    MsProgress(hero.percent / 100f, paused = hero.failed || idle, color = ringColor)

                    val run = st?.running
                    val line = run?.let {
                        listOfNotNull(
                            it.message,
                            Fmt.speed(it.speedBps),
                            if (it.state == "running") "${it.percent}%" else null,
                        ).joinToString(" · ")
                    }
                    if (!line.isNullOrBlank()) {
                        Text(line, style = MsMono, color = cs.onSurfaceVariant, maxLines = 2)
                    }
                    if (st?.state == "running") {
                        Text(
                            Liveness.sentence(s.health?.watchdog, s.beat?.sinceOutputS),
                            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                    }
                    if (hero.done) {
                        MsButton(stringResource(R.string.nav_new_job), onNewJob, Modifier.fillMaxWidth(), large = true)
                    }
                }

                SectionHeader("PIPELINE STAGES", trailing = if (st != null) "${st.doneCount}/${st.steps.size}" else null)
                if (st == null) {
                    repeat(4) { SkeletonCard(lines = 1) }
                } else {
                    st.steps.forEach { step ->
                        StepCard(step, busy == step.id) {
                            act(step.id, "/setup/retry", JSONObject().put("step", step.id))
                        }
                    }
                }

                if (peek.isNotEmpty()) {
                    MsCard(padding = 16.dp) {
                        SectionHeader("CONSOLE TEASER")
                        CardTitle(stringResource(R.string.setup_latest))
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(mc.consoleBg)
                                .border(1.dp, mc.cardBorder, RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            peek.forEach {
                                Text(it, style = MsMono, maxLines = 2, color = cs.onSurfaceVariant)
                            }
                        }
                        MsButton(stringResource(R.string.open_full_log), onOpenLogs, style = BtnStyle.Text)
                    }
                }

                Text(
                    stringResource(R.string.setup_model_credit),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                problem?.let { InfoRow(it, tone = Tone.Error) }
                if (idle) {
                    MsButton(
                        stringResource(R.string.setup_start),
                        { haptic(HapticFeedbackType.ContextClick); act("start", "/setup/start") },
                        Modifier.fillMaxWidth(),
                        large = true,
                        loading = busy == "start",
                        loadingText = stringResource(R.string.setup_starting),
                    )
                }
                if (hero.failed) {
                    MsButton(
                        stringResource(R.string.setup_retry_all),
                        { act("all", "/setup/retry") },
                        Modifier.fillMaxWidth(),
                        BtnStyle.Tonal,
                        loading = busy == "all",
                        loadingText = stringResource(R.string.setup_starting),
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun StepCard(step: SetupStep, retrying: Boolean, onRetry: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val mc = Ms.colors
    val failed = step.state == "failed"
    val subtitle = when {
        failed -> step.errorMessage ?: step.message
        step.state == "skipped" -> stringResource(R.string.step_skipped)
        step.state == "done" -> step.tookS?.let { stringResource(R.string.step_took, "%.2f".format(it)) } ?: step.message
        else -> step.message
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StepperRow(
            step.title,
            step.state,
            subtitle,
            if (step.state == "running") step.percent else null,
            error = failed,
            sub = if (step.sub.isNotEmpty() || (failed && step.logExcerpt.isNotEmpty())) {
                {
                    step.sub.forEach { sub ->
                        Row(
                            Modifier.fillMaxWidth().padding(start = 42.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(sub.title, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            Text(
                                stringResource(
                                    when (sub.state) {
                                        "done" -> R.string.sub_done
                                        "running" -> R.string.sub_running
                                        "skipped" -> R.string.sub_skipped
                                        "failed" -> R.string.sub_failed
                                        else -> R.string.sub_pending
                                    },
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = when (sub.state) {
                                    "done" -> mc.success
                                    "failed" -> cs.error
                                    "running" -> cs.primary
                                    else -> cs.onSurfaceVariant
                                },
                            )
                        }
                    }
                    if (failed && step.logExcerpt.isNotEmpty()) {
                        Text(
                            stringResource(R.string.setup_last_output),
                            Modifier.padding(start = 42.dp, top = 4.dp),
                            style = MaterialTheme.typography.labelMedium,
                        )
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(start = 42.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(mc.consoleBg)
                                .border(1.dp, mc.cardBorder, RoundedCornerShape(10.dp))
                                .padding(10.dp),
                        ) {
                            Text(
                                step.logExcerpt.takeLast(12).joinToString("\n"),
                                style = MsMono,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else null,
        )
        if (failed) {
            MsButton(
                stringResource(R.string.setup_retry_step),
                onRetry,
                Modifier.fillMaxWidth(),
                loading = retrying,
                loadingText = stringResource(R.string.setup_starting),
            )
        }
    }
}
