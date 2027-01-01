package com.motionsalt.upscaler.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
data class SetupHero(val percent: Int, val titleRes: Int, val stepIndex: Int, val stepCount: Int, val stepTitle: String?, val done: Boolean, val failed: Boolean)

fun setupHero(st: SetupStatus?): SetupHero {
    if (st == null) return SetupHero(0, R.string.setup_hero_idle, 0, 0, null, false, false)
    val done = st.state == "done"; val failed = st.state == "failed" || st.failed != null
    val current = st.running ?: st.failed
    val idx = if (done) st.steps.size else (st.doneCount + 1).coerceAtMost(st.steps.size.coerceAtLeast(1))
    return SetupHero(if (done) 100 else st.percent.coerceIn(0, 100), when { done -> R.string.setup_hero_done; failed -> R.string.setup_hero_failed; st.state == "running" -> R.string.setup_hero_running; else -> R.string.setup_hero_idle }, idx, st.steps.size, current?.title, done, failed)
}

@Composable
fun SetupScreen(s: SessionState, onBack: () -> Unit, onOpenLogs: () -> Unit, onNewJob: () -> Unit) {
    val st = s.setup
    val hero = setupHero(st)
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptics()
    val pair = s.pairing
    var busy by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var peek by remember { mutableStateOf<List<String>>(emptyList()) }
    val tick by SessionRepository.logTick.collectAsState()
    LaunchedEffect(pair?.id, tick) {
        if (pair != null) peek = withContext(Dispatchers.IO) { SessionRepository.logs.page(pair.id, LogFilter(), limit = 3).map { it.message } }
    }
    fun act(key: String, path: String, body: JSONObject = JSONObject()) {
        val p = pair ?: return
        busy = key; problem = null
        scope.launch {
            try { Api.call(p, path, "POST", body); SessionRepository.kick() } catch (e: ApiFailure) { problem = e.message; haptic(HapticFeedbackType.Reject) } finally { busy = null }
        }
    }
    val idle = st == null || st.state == "idle"
    Column(Modifier.fillMaxSize()) {
        AppTopBar(stringResource(R.string.setup_title), onBack = onBack)
        CenteredColumn {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                HeroCard(container = if (hero.failed) MaterialTheme.colorScheme.errorContainer else if (hero.done) Ms.colors.successContainer else MaterialTheme.colorScheme.primaryContainer) {
                    val onC = if (hero.failed) MaterialTheme.colorScheme.onErrorContainer else if (hero.done) Ms.colors.onSuccessContainer else MaterialTheme.colorScheme.onPrimaryContainer
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(hero.titleRes), style = MaterialTheme.typography.titleMedium, color = onC)
                            Text("${hero.percent}%", style = MaterialTheme.typography.displaySmall, color = onC)
                        }
                        LivenessChip(Liveness.from(s.health?.watchdog, s.reachable), s.beat?.sinceOutputS?.toInt())
                    }
                    MsProgress(hero.percent / 100f, paused = hero.failed || idle)
                    if (hero.stepCount > 0 && !hero.done) Text(stringResource(R.string.setup_step_of, hero.stepIndex, hero.stepCount, hero.stepTitle.orEmpty()), style = MaterialTheme.typography.bodyMedium, color = onC)
                    val run = st?.running
                    val line = run?.let { listOfNotNull(it.message, Fmt.speed(it.speedBps), if (it.state == "running") "${it.percent}%" else null).joinToString(" · ") }
                    if (!line.isNullOrBlank()) Text(line, style = MaterialTheme.typography.bodySmall, color = onC)
                    if (st?.state == "running") Text(Liveness.sentence(s.health?.watchdog, s.beat?.sinceOutputS), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall, color = onC)
                    if (hero.done) MsButton(stringResource(R.string.nav_new_job), onNewJob, Modifier.fillMaxWidth(), large = true)
                }
                if (st == null) { repeat(4) { SkeletonCard(lines = 1) } }
                else st.steps.forEach { step -> StepCard(step, busy == step.id) { act(step.id, "/setup/retry", JSONObject().put("step", step.id)) } }
                if (peek.isNotEmpty()) MsCard {
                    CardTitle(stringResource(R.string.setup_latest))
                    peek.forEach { Text(it, style = MsMono, maxLines = 2, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    MsButton(stringResource(R.string.open_full_log), onOpenLogs, style = BtnStyle.Text)
                }
                Text(stringResource(R.string.setup_model_credit), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                problem?.let { InfoRow(it, tone = Tone.Error) }
                if (idle) MsButton(stringResource(R.string.setup_start), { haptic(HapticFeedbackType.ContextClick); act("start", "/setup/start") }, Modifier.fillMaxWidth(), large = true, loading = busy == "start", loadingText = stringResource(R.string.setup_starting))
                if (hero.failed) MsButton(stringResource(R.string.setup_retry_all), { act("all", "/setup/retry") }, Modifier.fillMaxWidth(), BtnStyle.Text, loading = busy == "all", loadingText = stringResource(R.string.setup_starting))
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun StepCard(step: SetupStep, retrying: Boolean, onRetry: () -> Unit) {
    val failed = step.state == "failed"
    val subtitle = when {
        failed -> step.errorMessage ?: step.message
        step.state == "skipped" -> stringResource(R.string.step_skipped)
        step.state == "done" -> step.tookS?.let { stringResource(R.string.step_took, "%.2f".format(it)) } ?: step.message
        else -> step.message
    }
    StepperRow(
        step.title, step.state, subtitle, if (step.state == "running") step.percent else null, error = failed,
        sub = if (step.sub.isNotEmpty() || (failed && step.logExcerpt.isNotEmpty())) {
            {
                step.sub.forEach { sub ->
                    Row(Modifier.fillMaxWidth().padding(start = 40.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(sub.title, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(when (sub.state) { "done" -> R.string.sub_done; "running" -> R.string.sub_running; "skipped" -> R.string.sub_skipped; "failed" -> R.string.sub_failed; else -> R.string.sub_pending }), style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (failed && step.logExcerpt.isNotEmpty()) {
                    Text(stringResource(R.string.setup_last_output), Modifier.padding(start = 40.dp), style = MaterialTheme.typography.labelLarge)
                    Text(step.logExcerpt.takeLast(12).joinToString("\n"), Modifier.padding(start = 40.dp), style = MsMono)
                }
            }
        } else null,
    )
    if (failed) MsButton(stringResource(R.string.setup_retry_step), onRetry, Modifier.fillMaxWidth(), loading = retrying, loadingText = stringResource(R.string.setup_starting))
}
