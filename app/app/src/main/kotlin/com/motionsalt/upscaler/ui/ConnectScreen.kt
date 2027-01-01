@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package com.motionsalt.upscaler.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.motionsalt.colabhost.ColabAccount
import com.motionsalt.core.COLAB_NOTEBOOK
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.colab.ColabHostState
import com.motionsalt.upscaler.data.ConnectIssue
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.ui.components.*
import com.motionsalt.upscaler.ui.theme.Ms
import kotlinx.coroutines.launch

@Composable
fun issueText(issue: ConnectIssue): String = stringResource(
    when (issue) {
        ConnectIssue.Invalid -> R.string.err_invalid
        ConnectIssue.Insecure -> R.string.err_insecure
        ConnectIssue.Unreachable -> R.string.err_unreachable
        ConnectIssue.WrongSession -> R.string.err_wrong_session
        ConnectIssue.Unauthorized -> R.string.err_unauthorized
        ConnectIssue.AppOutdated -> R.string.err_app_outdated
        ConnectIssue.NotebookOutdated -> R.string.err_notebook_outdated
        ConnectIssue.Other -> R.string.err_other
    },
)

@Composable
fun ConnectScreen(
    state: SessionState,
    savedHint: String?,
    onConnect: (String) -> Unit,
    onReconnect: () -> Unit,
    onForget: () -> Unit,
    onClearIssue: () -> Unit,
    colabHostState: ColabHostState = ColabHostState(),
    onOpenColabInApp: () -> Unit = {},
    onOpenColabBrowser: () -> Unit = {},
    onStopColab: () -> Unit = {},
    onSwitchColabAccount: (ColabAccount) -> Unit = {},
    onManageAccounts: () -> Unit = onOpenColabInApp,
    onSelectAccount: (ColabAccount) -> Unit = {},
) {
    val ctx = LocalContext.current
    val snack = LocalSnack.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val mc = Ms.colors
    var code by remember { mutableStateOf("") }
    val connecting = state.phase == Phase.Connecting
    val issue = state.issue
    val issueMsg = issue?.let { issueText(it) }
    val scanFail = stringResource(R.string.err_scanner)
    val noBrowser = stringResource(R.string.err_no_browser)
    val copiedMsg = stringResource(R.string.connect_code_copied)
    val openCardHint = stringResource(R.string.connect_open_colab_for_code)
    val selectedAcc = colabHostState.accounts.firstOrNull { it.id == colabHostState.selectedAccountId }
        ?: colabHostState.accounts.firstOrNull()

    fun copyDetectedOrOpenColab() {
        val detected = colabHostState.lastDetectedCode
        if (!detected.isNullOrBlank()) {
            haptic(HapticFeedbackType.LongPress)
            copyToClipboard(ctx, "connection_code", detected)
            code = detected
            scope.launch { snack.showSnackbar(copiedMsg) }
        } else if (colabHostState.isSessionActive) {
            onOpenColabBrowser()
            scope.launch { snack.showSnackbar(openCardHint) }
        } else {
            onOpenColabInApp()
            scope.launch { snack.showSnackbar(openCardHint) }
        }
    }

    Column(Modifier.fillMaxSize().background(cs.background)) {
        Column {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BrandMark(36)
                        Column {
                            Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
                            Text(stringResource(R.string.connect_tagline), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                    }
                },
                actions = {
                    MsIconButton(
                        Icons.Rounded.Lock,
                        stringResource(R.string.colab_accounts_manage),
                        onManageAccounts,
                        modifier = Modifier.testTag("connect_top_accounts_btn"),
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = cs.surface),
            )
            HorizontalDivider(color = cs.outlineVariant.copy(alpha = if (mc.isDark) 0.45f else 0.55f))
        }

        CenteredColumn {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (issueMsg != null) {
                    InfoRow(issueMsg, icon = MsIcons.Error, tone = Tone.Error)
                }
                if (colabHostState.isSessionActive && !colabHostState.isBrowserVisible) {
                    ColabActiveIndicatorBar(
                        state = colabHostState,
                        onOpenColab = onOpenColabBrowser,
                        onStopColab = onStopColab,
                        onSwitchAccount = onSwitchColabAccount,
                        onManageAccounts = onManageAccounts,
                    )
                    if (!connecting && colabHostState.lastDetectedCode == null) {
                        InfoRow(stringResource(R.string.connect_waiting_code), tone = Tone.Info)
                    }
                }
                if (colabHostState.lastDetectedCode != null && !connecting) {
                    InfoRow(stringResource(R.string.connect_code_ready_hint), tone = Tone.Success)
                }

                HeroCard(padding = 14.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            SectionHeader(if (connecting) "PAIRING" else "GPU WORKSPACE")
                            Text(
                                stringResource(if (connecting) R.string.connect_hero_connecting else R.string.connect_hero_title),
                                style = MaterialTheme.typography.titleLarge,
                                color = cs.onSurface,
                            )
                            Text(
                                stringResource(
                                    if (connecting && state.fromDeepLink) R.string.connect_from_colab
                                    else if (connecting) R.string.connect_hero_connecting_body
                                    else R.string.connect_hero_body,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                        if (connecting) {
                            Spacer(Modifier.width(12.dp))
                            MsLoading(size = 44.dp)
                        }
                    }

                    // Google account picker inside subtle machined tray
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(cs.surfaceContainerLow.copy(alpha = if (mc.isDark) 0.72f else 0.90f))
                            .border(1.dp, mc.cardBorder, RoundedCornerShape(14.dp))
                            .padding(horizontal = 10.dp, vertical = 2.dp)
                            .testTag("connect_account_picker"),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (colabHostState.accounts.isEmpty()) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    stringResource(R.string.connect_no_account),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    onClick = onManageAccounts,
                                    enabled = !connecting,
                                    modifier = Modifier.testTag("connect_add_account_btn"),
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.colab_add_account))
                                }
                            }
                        } else {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    stringResource(R.string.connect_choose_account),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.onSurface,
                                )
                                TextButton(
                                    onClick = onManageAccounts,
                                    enabled = !connecting,
                                    modifier = Modifier.testTag("connect_manage_accounts_btn"),
                                ) {
                                    Text(stringResource(R.string.connect_manage_accounts))
                                }
                            }
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                colabHostState.accounts.forEach { acc ->
                                    val chosen = acc.id == selectedAcc?.id
                                    FilterChip(
                                        selected = chosen,
                                        onClick = { onSelectAccount(acc) },
                                        enabled = !connecting,
                                        label = { Text(acc.nickname) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = cs.primaryContainer,
                                            selectedLabelColor = cs.onPrimaryContainer,
                                        ),
                                        modifier = Modifier.testTag("connect_account_chip_${acc.id}"),
                                    )
                                }
                            }
                        }
                    }

                    MsButton(
                        stringResource(R.string.colab_open_in_app),
                        onOpenColabInApp,
                        Modifier.fillMaxWidth().testTag("open_colab_in_app_btn"),
                        icon = MsIcons.OpenInNew,
                        enabled = !connecting,
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        NumberedStep(1, stringResource(R.string.step_open), compact = true)
                        NumberedStep(2, stringResource(R.string.step_run), compact = true)
                        NumberedStep(3, stringResource(R.string.step_tap), compact = true)
                    }

                    TextButton(
                        onClick = { if (!openUrl(ctx, COLAB_NOTEBOOK)) scope.launch { snack.showSnackbar(noBrowser) } },
                        enabled = !connecting,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        modifier = Modifier.heightIn(min = 32.dp).testTag("chrome_fallback_btn"),
                    ) {
                        Icon(MsIcons.OpenInNew, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(stringResource(R.string.go_to_colab), style = MaterialTheme.typography.labelMedium, color = cs.primary)
                    }
                }

                MsCard(padding = 14.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        CardTitle(stringResource(R.string.paste_title))
                        Text("MANUAL", style = com.motionsalt.upscaler.ui.theme.MsEyebrow, color = cs.onSurfaceVariant)
                    }
                    MsButton(
                        text = stringResource(R.string.connect_copy_code),
                        onClick = ::copyDetectedOrOpenColab,
                        modifier = Modifier.fillMaxWidth().testTag("copy_connection_code_btn"),
                        style = BtnStyle.Tonal,
                        icon = MsIcons.ContentCopy,
                        enabled = !connecting,
                    )
                    FieldCard(
                        code,
                        { code = it; if (issue != null) onClearIssue() },
                        stringResource(R.string.field_code),
                        placeholder = stringResource(R.string.field_code_hint),
                        leading = MsIcons.Link,
                        error = issueMsg,
                        enabled = !connecting,
                        mono = true,
                        trailing = {
                            MsIconButton(MsIcons.ContentPaste, stringResource(R.string.paste), { code = clipboardText(ctx) })
                        },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MsButton(
                            stringResource(R.string.paste),
                            { code = clipboardText(ctx) },
                            Modifier.weight(1f),
                            BtnStyle.Tonal,
                            MsIcons.ContentPaste,
                            enabled = !connecting,
                        )
                        MsButton(
                            stringResource(R.string.scan_qr),
                            {
                                runCatching {
                                    GmsBarcodeScanning.getClient(ctx).startScan()
                                        .addOnSuccessListener { v -> v.rawValue?.let(onConnect) }
                                        .addOnFailureListener { scope.launch { snack.showSnackbar(scanFail) } }
                                }.onFailure { scope.launch { snack.showSnackbar(scanFail) } }
                            },
                            Modifier.weight(1f),
                            BtnStyle.Outlined,
                            MsIcons.QrScanner,
                            enabled = !connecting,
                        )
                    }
                    MsButton(
                        stringResource(R.string.connect),
                        { haptic(HapticFeedbackType.ContextClick); onConnect(code) },
                        Modifier.fillMaxWidth(),
                        icon = null,
                        loading = connecting,
                        loadingText = stringResource(R.string.connecting),
                        enabled = code.isNotBlank(),
                    )
                }

                if (savedHint != null) {
                    MsCard {
                        SectionHeader("PREVIOUS SESSION")
                        CardTitle(stringResource(R.string.recent_title))
                        Text(
                            stringResource(R.string.recent_sub, savedHint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            MsButton(
                                stringResource(R.string.reconnect),
                                onReconnect,
                                style = BtnStyle.Tonal,
                                loading = connecting,
                                loadingText = stringResource(R.string.connecting),
                            )
                            MsButton(stringResource(R.string.forget), onForget, style = BtnStyle.Text, enabled = !connecting)
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
