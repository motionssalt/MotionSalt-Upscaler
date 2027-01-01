package com.motionsalt.upscaler.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.motionsalt.core.Pairing
import com.motionsalt.core.SpeedReport
import com.motionsalt.core.o
import com.motionsalt.core.s
import com.motionsalt.upscaler.Api
import com.motionsalt.upscaler.ApiFailure
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.ui.components.*
import com.motionsalt.upscaler.ui.theme.Ms
import com.motionsalt.upscaler.ui.theme.MsMono
import com.motionsalt.upscaler.ui.theme.MsMonoSmall
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun SpeedLines(speed: SpeedReport) {
    val cs = MaterialTheme.colorScheme
    val mc = Ms.colors
    Text(
        stringResource(R.string.speed_fps, "%.2f".format(Locale.US, speed.fps), speed.frames.toString()),
        style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
        color = cs.onSurface,
    )
    speed.bottleneck?.let {
        Text(stringResource(R.string.speed_bottleneck, it), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
    }
    if (speed.stages.isNotEmpty() || speed.engine != null) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(mc.consoleBg)
                .border(1.dp, mc.cardBorder, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (speed.stages.isNotEmpty()) {
                Text(speed.stageLine, style = MsMono, color = cs.onSurface)
            }
            speed.engine?.let {
                Text(it, style = MsMonoSmall, color = cs.primary)
            }
        }
    }
}

@Composable
fun SpeedCard(speed: SpeedReport) {
    MsCard(Modifier.testTag("speed_card")) {
        SectionHeader("PERFORMANCE")
        CardTitle(stringResource(R.string.speed_title))
        SpeedLines(speed)
    }
}

/** Runs the backend speed test (synthetic frames, no video needed) and shows its report. */
@Composable
fun BenchmarkCard(pair: Pairing?) {
    val scope = rememberCoroutineScope()
    var state by remember(pair?.id) { mutableStateOf("idle") }
    var speed by remember(pair?.id) { mutableStateOf<SpeedReport?>(null) }
    var note by remember(pair?.id) { mutableStateOf<String?>(null) }
    var progress by remember(pair?.id) { mutableStateOf("") }

    fun show(r: org.json.JSONObject) {
        state = r.s("state") ?: "idle"
        speed = SpeedReport.parse(r.o("speed")) ?: speed
        note = r.s("error")
        progress = "${r.optInt("done")}/${r.optInt("frames")}"
    }

    LaunchedEffect(pair?.id) {
        if (pair != null) runCatching { Api.call(pair, "/benchmark") }.onSuccess { show(it) }
    }
    LaunchedEffect(pair?.id, state) {
        while (pair != null && state == "running") {
            delay(2000)
            runCatching { Api.call(pair, "/benchmark") }.onSuccess { show(it) }
        }
    }

    MsCard {
        SectionHeader("ENGINE BENCHMARK")
        CardTitle(stringResource(R.string.speed_test_title))
        Text(
            stringResource(R.string.speed_test_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state == "running") {
            Text(stringResource(R.string.speed_test_running, progress), style = MsMono, color = MaterialTheme.colorScheme.primary)
        }
        speed?.let { SpeedLines(it) }
        note?.let { InfoRow(it, tone = Tone.Error) }
        MsButton(
            stringResource(R.string.speed_test_run),
            {
                val p = pair ?: return@MsButton
                speed = null; note = null; state = "starting"
                scope.launch {
                    try {
                        show(Api.call(p, "/benchmark", "POST", org.json.JSONObject()))
                    } catch (e: ApiFailure) {
                        state = "idle"; note = e.message
                    }
                }
            },
            Modifier.fillMaxWidth().testTag("run_speed_test"),
            BtnStyle.Tonal,
            loading = state == "running" || state == "starting",
            loadingText = stringResource(R.string.speed_test_busy),
        )
    }
}
