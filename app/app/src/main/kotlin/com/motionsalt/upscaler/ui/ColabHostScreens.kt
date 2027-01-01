@file:OptIn(ExperimentalMaterial3Api::class)

package com.motionsalt.upscaler.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.motionsalt.colabhost.ColabAccount
import com.motionsalt.colabhost.ScreenSecurity
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.colab.ColabHostManager
import com.motionsalt.upscaler.colab.ColabHostMode
import com.motionsalt.upscaler.colab.ColabHostState
import com.motionsalt.upscaler.ui.components.*
import com.motionsalt.upscaler.ui.theme.Ms

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Keeps the active ColabHostWebView mounted in the root view hierarchy at non-zero size
 * even when minimized behind normal app screens, and applies FLAG_SECURE whenever visible.
 */
@Composable
fun ColabHostWebViewHost(state: ColabHostState) {
    val ctx = LocalContext.current
    val activity = remember(ctx) { ctx.findActivity() }
    val wv = if (state.hasWebView) ColabHostManager.webView else null

    LaunchedEffect(activity, state.isBrowserVisible) {
        if (activity != null) {
            ScreenSecurity.setSecure(activity, state.isBrowserVisible)
        }
    }
    DisposableEffect(activity) {
        onDispose {
            if (activity != null) ScreenSecurity.clear(activity)
        }
    }

    if (wv != null) {
        key(wv) {
            AndroidView(
                factory = {
                    wv.apply {
                        (parent as? ViewGroup)?.removeView(this)
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                    }
                },
                onRelease = { view -> (view.parent as? ViewGroup)?.removeView(view) },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("colab_host_webview"),
            )
        }
    }
}

/**
 * Full-screen restricted browser overlay shown when Colab Host is open.
 * Has no address bar or free browsing; enforces the allow-list and exposes minimize/reload/accounts/stop.
 */
@Composable
fun ColabHostBrowserOverlay(state: ColabHostState) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("colab_host_overlay"),
    ) {
        ColabHostChromeAndBanners(state)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            ColabHostWebViewHost(state)
            ColabHostPopupOverlay(state)
        }
    }
}

@Composable
fun ColabHostChromeAndBanners(state: ColabHostState) {
    BackHandler(enabled = state.isBrowserVisible) {
        ColabHostManager.navigateBackOrMinimize()
    }

    val account = state.activeAccount
    val subtitle = stringResource(
        if (state.mode == ColabHostMode.SignIn) R.string.colab_host_signin_subtitle else R.string.colab_host_subtitle,
    )

    Column(modifier = Modifier.fillMaxWidth().testTag("colab_host_chrome")) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 2.dp,
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = { ColabHostManager.minimizeBrowser() },
                        modifier = Modifier.testTag("colab_minimize_btn"),
                    ) {
                        Icon(
                            Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.colab_minimize),
                        )
                    }
                    Icon(
                        Icons.Rounded.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = account?.nickname ?: subtitle,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                    IconButton(onClick = { ColabHostManager.reload() }) {
                        Icon(
                            Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.colab_reload),
                        )
                    }
                    if (state.mode == ColabHostMode.SignIn) {
                        FilledTonalButton(
                            onClick = { ColabHostManager.completeSignIn() },
                            modifier = Modifier.testTag("colab_signin_done_btn"),
                        ) {
                            Text(stringResource(R.string.colab_signin_done))
                        }
                        Spacer(Modifier.width(4.dp))
                        TextButton(
                            onClick = { ColabHostManager.stopColabSession() },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.testTag("colab_stop_btn"),
                        ) {
                            Text(stringResource(R.string.colab_cancel))
                        }
                    } else {
                        IconButton(onClick = { ColabHostManager.openAccountsSheet() }) {
                            Icon(
                                Icons.Rounded.Person,
                                contentDescription = stringResource(R.string.colab_accounts_manage),
                            )
                        }
                        TextButton(
                            onClick = { com.motionsalt.upscaler.data.SessionRepository.requestStopConfirmation() },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            modifier = Modifier.testTag("colab_stop_btn"),
                        ) {
                            Icon(MsIcons.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.colab_stop_short))
                        }
                    }
                }
                if (state.isLoading && state.progress in 1..99) {
                    LinearProgressIndicator(
                        progress = { state.progress / 100f },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }

        if (!state.privacyNoticeAccepted) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.colab_privacy_notice),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { ColabHostManager.acceptPrivacyNotice() }) {
                        Text(stringResource(R.string.colab_got_it))
                    }
                }
            }
        }

        if (state.gpuUnavailableReason != null) {
            GpuLimitHelperBanner(
                accounts = state.accounts,
                activeAccountId = account?.id,
                onSwitchAccount = { ColabHostManager.openColab(it) },
                onAddAccount = { ColabHostManager.openAccountsSheet() },
                onDismiss = { ColabHostManager.dismissGpuBanner() },
            )
        }

        if (state.runtimeDisconnectedReason != null) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    Text(
                        text = stringResource(R.string.colab_disconnected_banner),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { ColabHostManager.reload() }) {
                        Text(stringResource(R.string.colab_reload))
                    }
                }
            }
        }

        val choice = state.pendingNavChoice
        if (choice != null) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier.fillMaxWidth().testTag("colab_unknown_host_choice"),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.colab_unknown_host_prompt, choice.host),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = { ColabHostManager.dismissBlockedNotice() },
                            modifier = Modifier.size(32.dp),
                        ) {
                            Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(
                            onClick = { ColabHostManager.allowPendingHostOnce() },
                            modifier = Modifier.testTag("colab_allow_once_btn"),
                        ) {
                            Text(stringResource(R.string.colab_allow_once))
                        }
                        OutlinedButton(
                            onClick = { ColabHostManager.openPendingHostInBrowser() },
                            modifier = Modifier.testTag("colab_open_browser_btn"),
                        ) {
                            Text(stringResource(R.string.colab_open_in_browser))
                        }
                    }
                }
            }
        } else if (state.blockedHostNotice != null || state.externalOpenFailed) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (state.externalOpenFailed) {
                            stringResource(R.string.colab_no_browser)
                        } else {
                            stringResource(R.string.colab_blocked_host, state.blockedHostNotice.orEmpty())
                        },
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = { ColabHostManager.dismissBlockedNotice() },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

    }
}

@Composable
fun ColabHostPopupOverlay(state: ColabHostState) {
            val popup = if (state.hasPopup) ColabHostManager.popupWebView else null
            if (popup != null) {
                Surface(
                    modifier = Modifier.fillMaxSize().padding(12.dp),
                    shape = MaterialTheme.shapes.large,
                    tonalElevation = 6.dp,
                    shadowElevation = 8.dp,
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.colab_popup_title),
                                style = MaterialTheme.typography.titleSmall,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = { ColabHostManager.closePopup() }) {
                                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.colab_cancel))
                            }
                        }
                        HorizontalDivider()
                        AndroidView(
                            factory = {
                                popup.apply {
                                    (parent as? ViewGroup)?.removeView(this)
                                    layoutParams = ViewGroup.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                        )
                    }
                }
            }
}

@Composable
fun GpuLimitHelperBanner(
    accounts: List<ColabAccount>,
    activeAccountId: String?,
    onSwitchAccount: (ColabAccount) -> Unit,
    onAddAccount: () -> Unit,
    onDismiss: (() -> Unit)? = null,
) {
    val others = accounts.filter { it.id != activeAccountId }
    Surface(
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier.fillMaxWidth().testTag("colab_gpu_helper"),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
                Text(
                    text = stringResource(R.string.colab_gpu_unavailable_msg),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.weight(1f),
                )
                if (onDismiss != null) {
                    IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                }
            }
            if (others.isNotEmpty()) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    others.forEach { acc ->
                        FilledTonalButton(onClick = { onSwitchAccount(acc) }) {
                            Text(stringResource(R.string.colab_try_account, acc.nickname))
                        }
                    }
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.colab_no_other_accounts),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onAddAccount) {
                        Text(stringResource(R.string.colab_add_account))
                    }
                }
            }
        }
    }
}

/**
 * Compact indicator shown in ConnectScreen and connected Shell when Colab Host runs minimized in background.
 */
@Composable
fun ColabActiveIndicatorBar(
    state: ColabHostState,
    onOpenColab: () -> Unit,
    onStopColab: () -> Unit,
    onSwitchAccount: (ColabAccount) -> Unit,
    onManageAccounts: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val account = state.activeAccount ?: return
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            onClick = onOpenColab,
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.fillMaxWidth().testTag("colab_active_indicator"),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    Icons.Rounded.Lock,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.colab_session_active_label, account.nickname),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(R.string.colab_session_active_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                TextButton(
                    onClick = onStopColab,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(stringResource(R.string.colab_stop_short))
                }
            }
        }

        if (state.gpuUnavailableReason != null) {
            GpuLimitHelperBanner(
                accounts = state.accounts,
                activeAccountId = account.id,
                onSwitchAccount = onSwitchAccount,
                onAddAccount = onManageAccounts,
            )
        }

        if (state.runtimeDisconnectedReason != null) {
            Surface(
                onClick = onOpenColab,
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth().testTag("colab_disconnected_indicator"),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(Icons.Rounded.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
                    Text(
                        text = stringResource(R.string.colab_disconnected_banner),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onOpenColab) {
                        Text(stringResource(R.string.open_colab))
                    }
                }
            }
        }
    }
}

@Composable
fun ColabAccountsSheet(
    state: ColabHostState,
    onDismiss: () -> Unit,
) {
    val bg = rememberBackgroundControls()
    var showAddDialog by remember { mutableStateOf(false) }
    var renamingAccount by remember { mutableStateOf<ColabAccount?>(null) }
    var confirmRemoveAll by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.colab_accounts_title),
                style = MaterialTheme.typography.titleLarge,
            )

            state.signInSavedNickname?.let { nick ->
                InfoRow(
                    text = stringResource(R.string.colab_signin_saved_notice, nick),
                    tone = Tone.Success,
                )
            }
            InfoRow(
                text = stringResource(R.string.colab_privacy_notice),
                icon = Icons.Rounded.Lock,
                tone = Tone.Info,
            )

            if (!state.multiProfileSupported) {
                InfoRow(
                    text = stringResource(R.string.colab_multiprofile_old_webview),
                    icon = Icons.Rounded.Warning,
                    tone = Tone.Warning,
                )
            }

            if (state.accounts.isEmpty()) {
                Text(
                    text = stringResource(R.string.colab_accounts_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                state.accounts.forEach { acc ->
                    val isActive = state.isSessionActive && state.activeAccount?.id == acc.id
                    MsCard(
                        container = MaterialTheme.colorScheme.surfaceContainerHigh,
                        padding = 14.dp,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Rounded.Person, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f)) {
                                Text(acc.nickname, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = stringResource(R.string.colab_account_isolated),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (isActive) {
                                StatusPill(stringResource(R.string.colab_account_active), Tone.Success)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MsButton(
                                text = stringResource(R.string.colab_open_as_account),
                                onClick = { ColabHostManager.openColab(acc) },
                                modifier = Modifier.weight(1f),
                            )
                            MsButton(
                                text = stringResource(R.string.colab_sign_in_account),
                                onClick = { ColabHostManager.openSignIn(acc) },
                                style = BtnStyle.Tonal,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { renamingAccount = acc }) {
                                Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.colab_rename))
                            }
                            TextButton(
                                onClick = { ColabHostManager.removeAccount(acc.id) },
                                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.colab_remove))
                            }
                        }
                    }
                }
            }

            MsButton(
                text = stringResource(R.string.colab_add_account),
                onClick = { showAddDialog = true },
                modifier = Modifier.fillMaxWidth(),
                icon = Icons.Rounded.Add,
                large = true,
            )

            if (state.accounts.isNotEmpty()) {
                MsButton(
                    text = stringResource(R.string.colab_remove_all),
                    onClick = { confirmRemoveAll = true },
                    modifier = Modifier.fillMaxWidth(),
                    style = BtnStyle.Outlined,
                    danger = true,
                )
            }

            HorizontalDivider()

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.colab_bg_limits_title), style = MaterialTheme.typography.titleSmall)
                Text(
                    text = stringResource(R.string.colab_bg_limits_body) + " " + stringResource(oemTipRes()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (!bg.battery) {
                    MsButton(
                        text = stringResource(R.string.colab_bg_fix_button),
                        onClick = bg.askBattery,
                        style = BtnStyle.Tonal,
                    )
                } else {
                    StatusPill(stringResource(R.string.colab_bg_exempt_ok), Tone.Success)
                }
            }
        }
    }

    if (showAddDialog) {
        val suggested = "Account ${state.accounts.size + 1}"
        NicknameDialog(
            title = stringResource(R.string.colab_add_account_title),
            initialValue = suggested,
            onDismiss = { showAddDialog = false },
            onConfirm = { nick ->
                showAddDialog = false
                ColabHostManager.acceptPrivacyNotice()
                ColabHostManager.addAccount(nick, openSignInImmediately = true)
            },
        )
    }

    val toRename = renamingAccount
    if (toRename != null) {
        NicknameDialog(
            title = stringResource(R.string.colab_rename_account_title),
            initialValue = toRename.nickname,
            onDismiss = { renamingAccount = null },
            onConfirm = { nick ->
                renamingAccount = null
                ColabHostManager.renameAccount(toRename.id, nick)
            },
        )
    }

    if (confirmRemoveAll) {
        AlertDialog(
            onDismissRequest = { confirmRemoveAll = false },
            title = { Text(stringResource(R.string.colab_remove_all_title)) },
            text = { Text(stringResource(R.string.colab_remove_all_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRemoveAll = false
                        ColabHostManager.removeAllAccounts()
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(stringResource(R.string.colab_confirm_remove))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemoveAll = false }) {
                    Text(stringResource(R.string.colab_cancel))
                }
            },
        )
    }
}

@Composable
private fun NicknameDialog(
    title: String,
    initialValue: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(stringResource(R.string.colab_account_nickname_label)) },
                placeholder = { Text(stringResource(R.string.colab_account_nickname_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = { onConfirm(text) }) {
                Text(stringResource(R.string.colab_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.colab_cancel))
            }
        },
    )
}
