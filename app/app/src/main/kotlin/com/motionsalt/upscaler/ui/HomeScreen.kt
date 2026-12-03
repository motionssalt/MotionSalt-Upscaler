package com.motionsalt.upscaler.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.motionsalt.core.Liveness
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.ui.components.*

enum class HeroKind { Connecting, FinishSetup, SettingUp, Ready, Working }

fun heroKind(s: SessionState): HeroKind = when {
    s.health == null -> HeroKind.Connecting
    s.activeJob != null -> HeroKind.Working
    s.health.setupState == "running" -> HeroKind.SettingUp
    s.health.setupState == "done" -> HeroKind.Ready
    else -> HeroKind.FinishSetup
}

@Composable
fun HomeScreen(
    s: SessionState, onSetup: () -> Unit, onNewJob: () -> Unit, onLogs: () -> Unit, onSelfTest: () -> Unit, onJob: (String) -> Unit, onDisconnect: () -> Unit,
) {
    val h = s.health
    val gpu = h?.gpu
    val kind = heroKind(s)
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        AppTopBar(stringResource(R.string.nav_home), subtitle = gpu?.name ?: stringResource(R.string.no_gpu_short), actions = {
            LivenessChip(Liveness.from(h?.watchdog, s.reachable), s.beat?.sinceOutputS?.toInt())
            Box {
                MsIconButton(Icons.Rounded.MoreVert, stringResource(R.string.more), { menu = true })
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.run_selftest)) }, { menu = false; onSelfTest() })
                    DropdownMenuItem({ Text(stringResource(R.string.disconnect)) }, { menu = false; onDisconnect() })
                }
            }
        })
        CenteredColumn {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!s.reachable && h != null) InfoRow(stringResource(R.string.home_unstable), icon = Icons.Rounded.Warning, tone = Tone.Warning)
                HeroCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(when (kind) {
                                HeroKind.Connecting -> R.string.hero_connecting; HeroKind.FinishSetup -> R.string.hero_finish; HeroKind.SettingUp -> R.string.hero_setting_up
                                HeroKind.Ready -> R.string.hero_ready; HeroKind.Working -> R.string.hero_working
                            }), style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                            Text(
                                if (gpu != null) stringResource(R.string.hero_gpu_line, gpu.name, Fmt.gb(gpu.memTotalMb))
                                else stringResource(R.string.no_gpu_long),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        if (kind == HeroKind.Connecting || kind == HeroKind.SettingUp || kind == HeroKind.Working) MsLoading()
                        else Icon(if (kind == HeroKind.Ready) Icons.Rounded.CheckCircle else Icons.Rounded.Warning, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    when (kind) {
                        HeroKind.Connecting -> Unit
                        HeroKind.FinishSetup -> MsButton(stringResource(R.string.finish_setup), onSetup, Modifier.fillMaxWidth(), large = true)
                        HeroKind.SettingUp -> MsButton(stringResource(R.string.view_setup), onSetup, Modifier.fillMaxWidth(), large = true)
                        HeroKind.Ready -> MsButton(stringResource(R.string.nav_new_job), onNewJob, Modifier.fillMaxWidth(), icon = Icons.Rounded.AddCircle, large = true)
                        HeroKind.Working -> MsButton(stringResource(R.string.view_job), { s.activeJob?.let { onJob(it.id) } }, Modifier.fillMaxWidth(), large = true)
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val tile = Modifier.widthIn(min = 112.dp)
                    if (gpu == null) { Skeleton(tile.height(92.dp), MaterialTheme.shapes.medium); Skeleton(tile.height(92.dp), MaterialTheme.shapes.medium) }
                    else {
                        StatTile(MsIcons.Bolt, "${gpu.util}%", stringResource(R.string.tile_gpu), tile)
                        StatTile(MsIcons.Memory, "%.1f / %s".format(gpu.memUsedMb / 1024.0, Fmt.gb(gpu.memTotalMb)), stringResource(R.string.tile_vram), tile)
                    }
                    StatTile(MsIcons.Folder, h?.diskFreeGb?.let { "%.0f GB".format(it) } ?: "–", stringResource(R.string.tile_disk), tile)
                }
                if (h != null && gpu == null) InfoRow(stringResource(R.string.no_gpu_hint), icon = Icons.Rounded.Warning, tone = Tone.Warning)
                MsCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CardTitle(stringResource(R.string.engine_title), Modifier.weight(1f))
                        val (label, tone) = when (h?.engineState) {
                            "ready" -> stringResource(R.string.engine_ready) to Tone.Success; "loading" -> stringResource(R.string.engine_loading) to Tone.Info
                            "failed" -> stringResource(R.string.engine_failed) to Tone.Error; else -> stringResource(R.string.engine_unloaded) to Tone.Neutral
                        }
                        StatusPill(label, tone)
                    }
                    val mode = when (h?.engineMode) { "tensorrt" -> "TensorRT"; "onnx" -> "ONNX"; else -> null }
                    val msg = listOfNotNull(mode, h?.engineMessage).joinToString(" · ")
                    if (msg.isNotBlank()) Text(msg, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                val job = s.activeJob
                if (job != null) MsCard(onClick = { onJob(job.id) }) {
                    CardTitle(job.stageTitle ?: stringResource(R.string.hero_working))
                    MsProgress(job.pct?.let { (it / 100).toFloat() })
                    Text(listOfNotNull(job.pct?.let { "${it.toInt()}%" }, Fmt.eta(job.etaS)?.let { stringResource(R.string.eta_left, it) }).joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MsButton(stringResource(R.string.nav_new_job), onNewJob, Modifier.weight(1f), BtnStyle.Tonal)
                    MsButton(stringResource(R.string.nav_logs), onLogs, Modifier.weight(1f), BtnStyle.Tonal)
                    MsButton(stringResource(R.string.selftest_short), onSelfTest, Modifier.weight(1f), BtnStyle.Tonal)
                }
                if (s.jobs != null && s.jobs.isEmpty() && kind == HeroKind.Ready) StateBlock(MsIcons.Movie, stringResource(R.string.home_empty_title), stringResource(R.string.home_empty_body), primary = stringResource(R.string.nav_new_job) to onNewJob)
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
