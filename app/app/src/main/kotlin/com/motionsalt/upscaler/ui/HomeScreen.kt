package com.motionsalt.upscaler.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.motionsalt.core.Liveness
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.ui.components.*
import com.motionsalt.upscaler.ui.theme.Ms
import com.motionsalt.upscaler.ui.theme.MsMonoSmall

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
    s: SessionState,
    onSetup: () -> Unit,
    onNewJob: () -> Unit,
    onLogs: () -> Unit,
    onSelfTest: () -> Unit,
    onJob: (String) -> Unit,
    onDisconnect: () -> Unit,
) {
    val h = s.health
    val gpu = h?.gpu
    val kind = heroKind(s)
    val cs = MaterialTheme.colorScheme
    val mc = Ms.colors
    var menu by remember { mutableStateOf(false) }

    val heroBlock: @Composable () -> Unit = {
        HeroCard {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionHeader(
                        when (kind) {
                            HeroKind.Working -> "ACTIVE RENDER"
                            HeroKind.SettingUp -> "INITIALIZING"
                            HeroKind.Ready -> "SESSION READY"
                            HeroKind.FinishSetup -> "SETUP REQUIRED"
                            HeroKind.Connecting -> "LINKING"
                        },
                    )
                    Text(
                        stringResource(
                            when (kind) {
                                HeroKind.Connecting -> R.string.hero_connecting
                                HeroKind.FinishSetup -> R.string.hero_finish
                                HeroKind.SettingUp -> R.string.hero_setting_up
                                HeroKind.Ready -> R.string.hero_ready
                                HeroKind.Working -> R.string.hero_working
                            },
                        ),
                        style = MaterialTheme.typography.headlineSmall,
                        color = cs.onSurface,
                    )
                    Text(
                        if (gpu != null) stringResource(R.string.hero_gpu_line, gpu.name, Fmt.gb(gpu.memTotalMb))
                        else stringResource(R.string.no_gpu_long),
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                    )
                }
                when (kind) {
                    HeroKind.Connecting -> MsLoading(size = 48.dp)
                    HeroKind.SettingUp -> MsRingProgress(
                        ((s.setup?.percent ?: s.health?.setupPercent ?: 0).coerceIn(0, 100) / 100f),
                        size = 76.dp,
                        strokeWidth = 6.dp,
                    ) {
                        AnimatedNumber(
                            (s.setup?.percent ?: s.health?.setupPercent ?: 0).coerceIn(0, 100).toFloat(),
                            style = MaterialTheme.typography.titleMedium,
                            color = cs.onSurface,
                            formatter = { "${it.toInt()}%" },
                        )
                    }
                    HeroKind.Working -> {
                        val pct = s.activeJob?.pct?.toFloat()?.coerceIn(0f, 100f)
                        MsRingProgress(pct?.let { it / 100f }, size = 76.dp, strokeWidth = 6.dp) {
                            if (pct != null) {
                                AnimatedNumber(pct, style = MaterialTheme.typography.titleMedium, color = cs.onSurface, formatter = { "${it.toInt()}%" })
                            } else {
                                MsLoading(size = 28.dp)
                            }
                        }
                    }
                    HeroKind.Ready -> MsRingProgress(1f, size = 68.dp, strokeWidth = 5.dp, color = mc.success) {
                        Icon(Icons.Rounded.CheckCircle, null, Modifier.size(30.dp), tint = mc.success)
                    }
                    HeroKind.FinishSetup -> MsRingProgress(0.15f, size = 68.dp, strokeWidth = 5.dp, color = mc.warning) {
                        Icon(Icons.Rounded.Warning, null, Modifier.size(28.dp), tint = mc.warning)
                    }
                }
            }
            when (kind) {
                HeroKind.Connecting -> Unit
                HeroKind.FinishSetup -> MsButton(stringResource(R.string.finish_setup), onSetup, Modifier.fillMaxWidth(), large = true)
                HeroKind.SettingUp -> MsButton(stringResource(R.string.view_setup), onSetup, Modifier.fillMaxWidth(), large = true)
                HeroKind.Ready -> MsButton(stringResource(R.string.nav_new_job), onNewJob, Modifier.fillMaxWidth(), icon = Icons.Rounded.AddCircle, large = true)
                HeroKind.Working -> MsButton(stringResource(R.string.view_job), { s.activeJob?.let { onJob(it.id) } }, Modifier.fillMaxWidth(), large = true)
            }
        }
    }

    val fontScale = LocalDensity.current.fontScale
    val narrow = LocalConfiguration.current.screenWidthDp < 350
    val detailBlock: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val scrollTiles = fontScale >= 1.4f
            val rowMod = if (scrollTiles) Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()) else Modifier.fillMaxWidth()
            Row(rowMod, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val tile = if (scrollTiles) Modifier.widthIn(min = 128.dp) else Modifier.weight(1f)
                val vramTile = if (scrollTiles) Modifier.widthIn(min = 148.dp) else Modifier.weight(1.35f)
                if (gpu == null) {
                    Skeleton(tile.height(74.dp), MaterialTheme.shapes.medium)
                    Skeleton(vramTile.height(74.dp), MaterialTheme.shapes.medium)
                } else {
                    StatTile(MsIcons.Bolt, "${gpu.util}%", stringResource(R.string.tile_gpu), tile)
                    StatTile(MsIcons.Memory, "%.1f / %s".format(gpu.memUsedMb / 1024.0, Fmt.gb(gpu.memTotalMb)), stringResource(R.string.tile_vram), vramTile)
                }
                StatTile(MsIcons.Folder, h?.diskFreeGb?.let { "%.0f GB".format(it) } ?: "–", stringResource(R.string.tile_disk), tile)
            }
            if (h != null && gpu == null) InfoRow(stringResource(R.string.no_gpu_hint), icon = Icons.Rounded.Warning, tone = Tone.Warning)

            MsCard(padding = 18.dp) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CardTitle(stringResource(R.string.engine_title), Modifier.weight(1f))
                    val (label, tone) = when (h?.engineState) {
                        "ready" -> stringResource(R.string.engine_ready) to Tone.Success
                        "loading" -> stringResource(R.string.engine_loading) to Tone.Info
                        "failed" -> stringResource(R.string.engine_failed) to Tone.Error
                        else -> stringResource(R.string.engine_unloaded) to Tone.Neutral
                    }
                    StatusPill(label, tone, live = h?.engineState == "loading")
                }
                val mode = when (h?.engineMode) { "tensorrt" -> "TensorRT"; "onnx" -> "ONNX"; else -> null }
                val msg = listOfNotNull(mode, h?.engineMessage).joinToString(" · ")
                if (msg.isNotBlank()) Text(msg, style = MsMonoSmall, color = cs.onSurfaceVariant)
            }

            val job = s.activeJob
            if (job != null) {
                MsCard(onClick = { onJob(job.id) }, padding = 18.dp) {
                    SectionHeader("RUNNING JOB")
                    CardTitle(job.stageTitle ?: stringResource(R.string.hero_working))
                    MsProgress(job.pct?.let { (it / 100).toFloat() })
                    Text(
                        listOfNotNull(
                            job.pct?.let { "${it.toInt()}%" },
                            Fmt.eta(job.etaS)?.let { stringResource(R.string.eta_left, it) },
                        ).joinToString(" · "),
                        style = MsMonoSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            }

            if (fontScale >= 1.4f || narrow) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MsButton(stringResource(R.string.nav_new_job), onNewJob, Modifier.weight(1f), BtnStyle.Tonal)
                        MsButton(stringResource(R.string.nav_logs), onLogs, Modifier.weight(1f), BtnStyle.Tonal)
                    }
                    MsButton(stringResource(R.string.selftest_short), onSelfTest, Modifier.fillMaxWidth(), BtnStyle.Outlined)
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MsButton(stringResource(R.string.nav_new_job), onNewJob, Modifier.weight(1f), BtnStyle.Tonal)
                    MsButton(stringResource(R.string.nav_logs), onLogs, Modifier.weight(1f), BtnStyle.Tonal)
                    MsButton(stringResource(R.string.selftest_short), onSelfTest, Modifier.weight(1f), BtnStyle.Outlined)
                }
            }
        }
    }

    Column(Modifier.fillMaxSize().background(cs.background)) {
        AppTopBar(
            stringResource(R.string.nav_home),
            subtitle = gpu?.name ?: stringResource(R.string.no_gpu_short),
            actions = {
                LivenessChip(Liveness.from(h?.watchdog, s.reachable), s.beat?.sinceOutputS?.toInt())
                Box {
                    MsIconButton(Icons.Rounded.MoreVert, stringResource(R.string.more), { menu = true })
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text(stringResource(R.string.run_selftest)) }, { menu = false; onSelfTest() })
                        DropdownMenuItem({ Text(stringResource(R.string.disconnect)) }, { menu = false; onDisconnect() })
                    }
                }
            },
        )
        if (isWide()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Row(
                    Modifier
                        .widthIn(max = 1040.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Column(Modifier.weight(1.05f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (!s.reachable && h != null) InfoRow(stringResource(R.string.home_unstable), icon = Icons.Rounded.Warning, tone = Tone.Warning)
                        heroBlock()
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        detailBlock()
                    }
                }
            }
        } else {
            CenteredColumn {
                Column(
                    Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (!s.reachable && h != null) InfoRow(stringResource(R.string.home_unstable), icon = Icons.Rounded.Warning, tone = Tone.Warning)
                    heroBlock()
                    detailBlock()
                    if (s.jobs != null && s.jobs.isEmpty() && kind == HeroKind.Ready) {
                        StateBlock(
                            MsIcons.Movie,
                            stringResource(R.string.home_empty_title),
                            stringResource(R.string.home_empty_body),
                            illustration = IllustrationKind.FilmStrip,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}
