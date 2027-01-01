package com.motionsalt.upscaler.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.data.SelfTestUi
import com.motionsalt.upscaler.ui.components.*

@Composable
fun SelfTestScreen(ui: SelfTestUi, onRun: () -> Unit, onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        AppTopBar(stringResource(R.string.st_title), onBack = onBack)
        CenteredColumn {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val st = ui.status
                val running = ui.starting || (st != null && !st.finished)
                if (st == null) Text(stringResource(R.string.st_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ui.error?.let { InfoRow(it, icon = MsIcons.Error, tone = Tone.Error) }
                if (st != null && st.finished) {
                    if (st.failedCount == 0) InfoRow(stringResource(R.string.st_pass), tone = Tone.Info) else InfoRow(stringResource(R.string.st_fail, st.failedCount), icon = MsIcons.Error, tone = Tone.Warning)
                }
                st?.checks?.forEach { c -> StepperRow(c.title, c.stepState, c.message, null, error = c.state == "fail") }
                if (running && st?.checks.isNullOrEmpty()) { SkeletonCard(lines = 1); SkeletonCard(lines = 1) }
                MsButton(stringResource(if (st?.finished == true) R.string.st_again else R.string.st_run), onRun, Modifier.fillMaxWidth().testTag("run_selftest"), large = true, loading = running, loadingText = stringResource(R.string.st_running))
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
