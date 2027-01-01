package com.motionsalt.upscaler.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.motionsalt.core.Pairing
import com.motionsalt.core.SpeedReport
import com.motionsalt.core.o
import com.motionsalt.core.s
import com.motionsalt.upscaler.Api
import com.motionsalt.upscaler.ApiFailure
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.ui.components.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SpeedLines(speed: SpeedReport) {
    Text(stringResource(R.string.speed_fps, "%.2f".format(java.util.Locale.US, speed.fps), speed.frames.toString()), style = MaterialTheme.typography.titleMedium)
    speed.bottleneck?.let { Text(stringResource(R.string.speed_bottleneck, it), style = MaterialTheme.typography.bodyMedium) }
    if (speed.stages.isNotEmpty()) Text(speed.stageLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    speed.engine?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
}

@Composable
fun SpeedCard(speed: SpeedReport) {
    MsCard(Modifier.testTag("speed_card")) {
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
        CardTitle(stringResource(R.string.speed_test_title))
        Text(stringResource(R.string.speed_test_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (state == "running") Text(stringResource(R.string.speed_test_running, progress), style = MaterialTheme.typography.bodyMedium)
        speed?.let { SpeedLines(it) }
        note?.let { InfoRow(it, tone = Tone.Error) }
        MsButton(stringResource(R.string.speed_test_run), {
            val p = pair ?: return@MsButton
            speed = null; note = null; state = "starting"
            scope.launch {
                try { show(Api.call(p, "/benchmark", "POST", org.json.JSONObject())) } catch (e: ApiFailure) { state = "idle"; note = e.message }
            }
        }, Modifier.fillMaxWidth().testTag("run_speed_test"), BtnStyle.Tonal, loading = state == "running" || state == "starting", loadingText = stringResource(R.string.speed_test_busy))
    }
}
