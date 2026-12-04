package com.motionsalt.upscaler.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.ui.theme.MsTheme

@Composable
fun AppRoot(vm: AppViewModel, onSystemBars: (Boolean) -> Unit) {
    val s by SessionRepository.state.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(s.phase) { if (s.phase == Phase.Disconnected) vm.reset() }
    MsTheme(vm.theme, vm.dynamic) {
        val lightBars = MaterialTheme.colorScheme.surface.luminance() > .5f
        SideEffect { onSystemBars(lightBars) }
        CompositionLocalProvider(LocalSnack provides snack) {
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                when {
                    !vm.onboarded -> OnboardingScreen(vm::finishOnboarding)
                    s.phase == Phase.Connected -> Shell(vm, s)
                    s.phase == Phase.Ended -> SessionEndedScreen(s, SessionRepository::tryReconnect) { vm.reset(); SessionRepository.toConnect() }
                    s.phase == Phase.Disconnected -> DisconnectedScreen(SessionRepository.hasSaved, { vm.reset(); SessionRepository.toConnect() }, { vm.reset(); SessionRepository.reconnect() })
                    else -> ConnectScreen(s, SessionRepository.savedHostHint, { SessionRepository.connect(it) }, SessionRepository::reconnect, { SessionRepository.forgetSaved(); SessionRepository.clearIssue() }, SessionRepository::clearIssue)
                }
            }
        }
    }
}
