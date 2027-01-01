package com.motionsalt.upscaler.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.motionsalt.core.COLAB_NOTEBOOK
import com.motionsalt.core.VerdictText
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.colab.ColabHostManager
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.ui.components.*

/** Colab died or the tunnel is gone (watchdog dead, repeated failures, HTTP 530/502/503/504/404). */
@Composable
fun SessionEndedScreen(s: SessionState, onReconnect: () -> Unit, onPairNew: () -> Unit) {
    val ctx = LocalContext.current
    Scaffold(containerColor = MaterialTheme.colorScheme.background, contentWindowInsets = WindowInsets.safeDrawing) { pad ->
        CenteredColumn(Modifier.padding(pad)) {
            Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                StateBlock(
                    Icons.Rounded.Warning, stringResource(R.string.ended_title),
                    endedBody(s, stringResource(if (s.reconnectFailed) R.string.ended_still_cant else R.string.ended_body)), tone = Tone.Warning,
                    illustration = IllustrationKind.ConnectionNode,
                    primary = stringResource(R.string.try_reconnect) to onReconnect, loadingPrimary = s.reconnecting,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MsButton(stringResource(R.string.open_colab), { openUrl(ctx, COLAB_NOTEBOOK) }, style = BtnStyle.Text, icon = MsIcons.OpenInNew)
                    MsButton(stringResource(R.string.pair_new), onPairNew, style = BtnStyle.Text)
                }
                val clipboard = LocalClipboardManager.current
                MsButton(stringResource(R.string.copy_diagnostics), { clipboard.setText(AnnotatedString(diagnosticsText(s))) }, style = BtnStyle.Text)
            }
        }
    }
}

/** Verdict from the black box when there is one, otherwise the generic text plus the last time we heard from Colab. */
fun endedBody(s: SessionState, generic: String): String {
    val at = s.lastSignalMs?.let { SimpleDateFormat("HH:mm", Locale.US).format(Date(it)) }
    val why = s.loss?.text ?: s.verdict?.let { VerdictText.message(it, at) }
        ?: if (at != null) "No signal since $at." else null
    return listOfNotNull(why, s.lastState, generic).joinToString("\n")
}

fun diagnosticsText(s: SessionState): String = s.diagnostics
    ?: "No diagnostics from Colab. Verdict: ${s.verdict ?: "unknown"}; last signal (ms): ${s.lastSignalMs ?: "unknown"}"

/** Calm end state after stopping everything or leaving the session. */
@Composable
fun DisconnectedScreen(
    canReconnect: Boolean,
    onPairNew: () -> Unit,
    onReconnect: () -> Unit,
    unreachableColab: Boolean = false,
    noPairing: Boolean = false,
    onOpenColab: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val bodyRes = when {
        unreachableColab -> R.string.disc_body_unreachable
        noPairing -> R.string.disc_body_no_pairing
        canReconnect -> R.string.disc_body_left_running
        else -> R.string.disc_body
    }
    Scaffold(containerColor = MaterialTheme.colorScheme.background, contentWindowInsets = WindowInsets.safeDrawing) { pad ->
        CenteredColumn(Modifier.padding(pad)) {
            Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
                StateBlock(
                    if (unreachableColab) Icons.Rounded.Warning else Icons.Rounded.CheckCircle,
                    stringResource(R.string.disc_title),
                    stringResource(bodyRes),
                    tone = if (unreachableColab) Tone.Warning else Tone.Success,
                    illustration = if (unreachableColab) IllustrationKind.AlertCrest else IllustrationKind.CheckShield,
                    primary = stringResource(R.string.pair_new_session) to onPairNew,
                )
                if (unreachableColab || noPairing) {
                    MsButton(
                        stringResource(R.string.open_colab),
                        { onOpenColab?.invoke() ?: openUrl(ctx, COLAB_NOTEBOOK) },
                        style = BtnStyle.Tonal,
                        icon = MsIcons.OpenInNew,
                    )
                }
                if (canReconnect) MsButton(stringResource(R.string.reconnect), onReconnect, style = BtnStyle.Text)
            }
        }
    }
}

@Composable
fun StopEverythingSheet(
    s: SessionState,
    onDismiss: () -> Unit,
    onConfirmStop: () -> Unit,
    onLeaveRunning: () -> Unit,
) {
    val haptic = rememberHaptics()
    val hasActiveJob = s.activeJob != null
    val working = s.stopInProgress
    MsSheet(onDismiss, stringResource(R.string.disc_sheet_title), stringResource(R.string.disc_sheet_body)) {
        if (hasActiveJob) {
            InfoRow(stringResource(R.string.stop_all_job_running), icon = Icons.Rounded.Warning, tone = Tone.Error)
        }
        MsButton(
            stringResource(R.string.stop_all_confirm),
            { haptic(HapticFeedbackType.Confirm); onConfirmStop() },
            Modifier.fillMaxWidth().testTag("confirm_stop_everything_btn"),
            BtnStyle.Tonal,
            danger = true,
            loading = working,
            loadingText = stringResource(R.string.disconnecting),
            large = true,
        )
        MsButton(
            stringResource(R.string.stop_all_cancel),
            onDismiss,
            Modifier.fillMaxWidth().testTag("cancel_stop_btn"),
            BtnStyle.Text,
            enabled = !working,
        )
        if (s.pairing != null) {
            MsButton(
                stringResource(R.string.stop_all_leave_running),
                { onLeaveRunning() },
                Modifier.fillMaxWidth().testTag("leave_session_running_btn"),
                BtnStyle.Text,
                enabled = !working,
            )
        }
    }
}
