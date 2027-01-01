package com.motionsalt.upscaler.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.data.SelfTestUi
import com.motionsalt.upscaler.ui.components.*
import com.motionsalt.upscaler.ui.theme.Ms

@Composable
fun SelfTestScreen(ui: SelfTestUi, onRun: () -> Unit, onBack: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val mc = Ms.colors
    val st = ui.status
    val running = ui.starting || (st != null && !st.finished)
    val passed = st?.checks?.count { it.state == "pass" } ?: 0
    val total = st?.checks?.size ?: 0
    val allPass = st != null && st.finished && st.failedCount == 0

    Column(Modifier.fillMaxSize().background(cs.background)) {
        AppTopBar(stringResource(R.string.st_title), onBack = onBack)
        CenteredColumn {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HeroCard(
                    glowColor = when {
                        st != null && st.finished && st.failedCount > 0 -> mc.warning.copy(alpha = 0.22f)
                        allPass -> mc.success.copy(alpha = 0.22f)
                        else -> mc.heroGlow
                    },
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            SectionHeader("DIAGNOSTICS")
                            Text(
                                stringResource(R.string.st_title),
                                style = MaterialTheme.typography.headlineSmall,
                                color = cs.onSurface,
                            )
                            Text(
                                when {
                                    st == null -> stringResource(R.string.st_intro)
                                    running -> stringResource(R.string.st_running)
                                    allPass -> stringResource(R.string.st_pass)
                                    else -> stringResource(R.string.st_fail, st.failedCount)
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurfaceVariant,
                            )
                        }
                        when {
                            running -> MsLoading(size = 44.dp)
                            allPass -> MsRingProgress(1f, size = 64.dp, strokeWidth = 5.dp, color = mc.success) {
                                Icon(Icons.Rounded.CheckCircle, null, Modifier.size(28.dp), tint = mc.success)
                            }
                            st != null && st.finished -> MsRingProgress(
                                if (total > 0) passed.toFloat() / total else 0f,
                                size = 64.dp,
                                strokeWidth = 5.dp,
                                color = mc.warning,
                            ) {
                                Text("$passed/$total", style = MaterialTheme.typography.labelLarge, color = cs.onSurface)
                            }
                        }
                    }
                    MsButton(
                        stringResource(if (st?.finished == true) R.string.st_again else R.string.st_run),
                        onRun,
                        Modifier.fillMaxWidth().testTag("run_selftest"),
                        large = true,
                        loading = running,
                        loadingText = stringResource(R.string.st_running),
                    )
                }

                ui.error?.let { InfoRow(it, icon = MsIcons.Error, tone = Tone.Error) }
                if (st != null && st.finished) {
                    if (st.failedCount == 0) InfoRow(stringResource(R.string.st_pass), tone = Tone.Success)
                    else InfoRow(stringResource(R.string.st_fail, st.failedCount), icon = MsIcons.Error, tone = Tone.Warning)
                }
                if (st?.checks?.isNotEmpty() == true) {
                    SectionHeader("CHECKS", trailing = "$passed/$total")
                    st.checks.forEach { c ->
                        StepperRow(c.title, c.stepState, c.message, null, error = c.state == "fail")
                    }
                }
                if (running && st?.checks.isNullOrEmpty()) {
                    SkeletonCard(lines = 1)
                    SkeletonCard(lines = 1)
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
