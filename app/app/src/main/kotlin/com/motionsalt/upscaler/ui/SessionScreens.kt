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
    Scaffold(containerColor = MaterialTheme.colorScheme.surface, contentWindowInsets = WindowInsets.safeDrawing) { pad ->
        CenteredColumn(Modifier.padding(pad)) {
            Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                StateBlock(
                    Icons.Rounded.Warning, stringResource(R.string.ended_title),
                    endedBody(s, stringResource(if (s.reconnectFailed) R.string.ended_still_cant else R.string.ended_body)), tone = Tone.Warning,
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

/** Calm end state after the user disconnects. */
@Composable
fun DisconnectedScreen(canReconnect: Boolean, onPairNew: () -> Unit, onReconnect: () -> Unit) {
    Scaffold(containerColor = MaterialTheme.colorScheme.surface, contentWindowInsets = WindowInsets.safeDrawing) { pad ->
        CenteredColumn(Modifier.padding(pad)) {
            Column(Modifier.fillMaxSize().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                StateBlock(Icons.Rounded.CheckCircle, stringResource(R.string.disc_title), stringResource(R.string.disc_body), primary = stringResource(R.string.pair_new_session) to onPairNew)
                if (canReconnect) MsButton(stringResource(R.string.reconnect), onReconnect, style = BtnStyle.Text)
            }
        }
    }
}

@Composable
fun DisconnectSheet(onDismiss: () -> Unit) {
    var stopColab by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    val haptic = rememberHaptics()
    MsSheet(onDismiss, stringResource(R.string.disc_sheet_title), stringResource(R.string.disc_sheet_body)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.disc_also_stop), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(stopColab, { stopColab = it }, enabled = !working)
        }
        MsButton(stringResource(R.string.disconnect), { working = true; haptic(HapticFeedbackType.Confirm); SessionRepository.disconnect(stopColab); if (stopColab) ColabHostManager.stopColabSession() }, Modifier.fillMaxWidth(), BtnStyle.Tonal, danger = true, loading = working, loadingText = stringResource(R.string.disconnecting), large = true)
        MsButton(stringResource(R.string.stay_connected), onDismiss, Modifier.fillMaxWidth(), BtnStyle.Text, enabled = !working)
    }
}
