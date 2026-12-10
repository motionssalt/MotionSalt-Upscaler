package com.motionsalt.upscaler.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.colab.ColabHostManager
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.Loadable
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.data.Workspace
import kotlinx.coroutines.launch
import com.motionsalt.upscaler.ui.theme.MsTheme

@Composable
fun AppRoot(vm: AppViewModel, onSystemBars: (Boolean) -> Unit) {
    val s by SessionRepository.state.collectAsStateWithLifecycle()
    val ch by ColabHostManager.state.collectAsStateWithLifecycle()
    val work by Workspace.state.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(s.phase) { if (s.phase == Phase.Disconnected) vm.reset() }
    MsTheme(vm.theme, vm.dynamic) {
        val lightBars = MaterialTheme.colorScheme.surface.luminance() > .5f
        SideEffect { onSystemBars(lightBars) }
        CompositionLocalProvider(LocalSnack provides snack) {
            Box(Modifier.fillMaxSize()) {
                // Keep the WebView in one permanent slot at non-zero size so toggling visibility never detaches it.
                if (ch.hasWebView) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .then(if (ch.isBrowserVisible) Modifier.windowInsetsPadding(WindowInsets.safeDrawing).testTag("colab_host_overlay") else Modifier),
                        ) {
                            if (ch.isBrowserVisible) {
                                ColabHostChromeAndBanners(ch)
                            }
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                ColabHostWebViewHost(ch)
                                if (ch.isBrowserVisible) {
                                    ColabHostPopupOverlay(ch)
                                }
                            }
                        }
                    }
                }
                if (!ch.isBrowserVisible) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                        when {
                            !vm.onboarded -> OnboardingScreen(vm::finishOnboarding)
                            s.phase == Phase.Connected -> Shell(
                                vm = vm,
                                s = s,
                                colabHostState = ch,
                                onOpenColab = ColabHostManager::showBrowser,
                                onStopColab = SessionRepository::requestStopConfirmation,
                                onSwitchAccount = { ColabHostManager.openColab(it) },
                                onManageAccounts = ColabHostManager::openAccountsSheet,
                            )
                            s.phase == Phase.Ended -> SessionEndedScreen(s, SessionRepository::tryReconnect) {
                                vm.reset(); SessionRepository.toConnect()
                            }
                            s.phase == Phase.Disconnected -> DisconnectedScreen(
                                canReconnect = SessionRepository.hasSaved,
                                onPairNew = { vm.reset(); SessionRepository.toConnect() },
                                onReconnect = { vm.reset(); SessionRepository.reconnect() },
                                unreachableColab = s.stoppedWithUnreachableColab,
                                noPairing = s.stoppedWithNoPairing,
                            )
                            else -> ConnectScreen(
                                state = s,
                                savedHint = SessionRepository.savedHostHint,
                                onConnect = { SessionRepository.connect(it) },
                                onReconnect = SessionRepository::reconnect,
                                onForget = { SessionRepository.forgetSaved(); SessionRepository.clearIssue() },
                                onClearIssue = SessionRepository::clearIssue,
                                colabHostState = ch,
                                onOpenColabInApp = ColabHostManager::openColabSelectedOrPrompt,
                                onOpenColabBrowser = ColabHostManager::showBrowser,
                                onStopColab = SessionRepository::requestStopConfirmation,
                                onSwitchColabAccount = { ColabHostManager.openColab(it) },
                                onManageAccounts = ColabHostManager::openAccountsSheet,
                                onSelectAccount = { ColabHostManager.selectAccount(it.id) },
                            )
                        }
                    }
                }
                if (ch.showAccountsSheet) {
                    ColabAccountsSheet(
                        state = ch,
                        onDismiss = ColabHostManager::closeAccountsSheet,
                    )
                }
                if (s.stopConfirmVisible) {
                    StopEverythingSheet(
                        s = s,
                        onDismiss = SessionRepository::dismissStopConfirmation,
                        onConfirmStop = SessionRepository::stopEverything,
                        onLeaveRunning = SessionRepository::leaveSessionRunning,
                    )
                }
                work.pendingPresetImport?.let { res ->
                    PresetImportDialog(
                        result = res,
                        connected = work.caps is Loadable.Ready,
                        onDismiss = Workspace::dismissPresetImport,
                        onConfirm = { name, applyNow ->
                            val savedName = Workspace.confirmImportPreset(name, applyNow)
                            if (savedName != null) {
                                scope.launch {
                                    snack.showSnackbar(ctx.getString(R.string.preset_imported_notice, savedName))
                                }
                            }
                        },
                    )
                }
            }
        }
    }
}
