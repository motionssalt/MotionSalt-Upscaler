package com.motionsalt.upscaler.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.stringResource
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.ui.components.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.motionsalt.upscaler.data.JobActions
import com.motionsalt.upscaler.data.SelfTestRunner
import com.motionsalt.upscaler.data.Workspace
import kotlinx.coroutines.flow.collect

private class NavItem(val dest: Dest, val label: Int, val icon: ImageVector)

private val ITEMS = listOf(
    NavItem(Dest.Home, R.string.nav_home, Icons.Rounded.Home),
    NavItem(Dest.NewJob, R.string.nav_new_job, Icons.Rounded.AddCircle),
    NavItem(Dest.Jobs, R.string.nav_jobs, MsIcons.History),
    NavItem(Dest.Logs, R.string.nav_logs, MsIcons.Terminal),
    NavItem(Dest.Settings, R.string.nav_settings, Icons.Rounded.Settings),
)

/** The one navigation structure: bottom bar on phones, rail from 600dp; pushed screens hide it. */
@Composable
fun Shell(vm: AppViewModel, s: SessionState) {
    val wide = isWide()
    val haptic = rememberHaptics()
    val snack = LocalSnack.current
    var disconnecting by remember { mutableStateOf(false) }
    val top = vm.top
    PredictiveBackHandler(enabled = top != null || vm.dest != Dest.Home) { gesture ->
        gesture.collect { }
        vm.back()
    }
    val select: (Dest) -> Unit = { haptic(HapticFeedbackType.ContextClick); vm.go(it) }
    Scaffold(
        snackbarHost = { SnackbarHost(snack) }, containerColor = MaterialTheme.colorScheme.surface, contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            if (!wide && top == null) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                ITEMS.forEach { i -> NavigationBarItem(vm.dest == i.dest, { select(i.dest) }, { Icon(i.icon, null) }, label = { Text(stringResource(i.label)) }, alwaysShowLabel = true) }
            }
        },
    ) { pad ->
        Row(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad)) {
            if (wide && top == null) NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                ITEMS.forEach { i -> NavigationRailItem(vm.dest == i.dest, { select(i.dest) }, { Icon(i.icon, null) }, label = { Text(stringResource(i.label)) }, alwaysShowLabel = true) }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                AnimatedContent(targetState = top ?: vm.dest, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "screen") { target ->
                    Screens(vm, s, target) { disconnecting = true }
                }
            }
        }
    }
    if (disconnecting) DisconnectSheet { disconnecting = false }
}

@Composable
private fun Screens(vm: AppViewModel, s: SessionState, target: Any, askDisconnect: () -> Unit) {
    when (target) {
        Dest.Home -> HomeScreen(s, { vm.push(Push.Setup) }, { vm.go(Dest.NewJob) }, { vm.go(Dest.Logs) }, { vm.push(Push.SelfTest) }, { vm.push(Push.JobDetail(it)) }, askDisconnect)
        Dest.Settings -> SettingsScreen(vm, s, { vm.push(Push.SelfTest) }, askDisconnect)
        Push.Setup -> SetupScreen(s, { vm.back() }, { vm.go(Dest.Logs) }, { vm.go(Dest.NewJob) })
        Dest.NewJob -> NewJobHost(vm, s)
        Dest.Logs -> LogsHost()
        Push.SelfTest -> { val ui by SelfTestRunner.ui.collectAsStateWithLifecycle(); SelfTestScreen(ui, SelfTestRunner::start) { vm.back() } }
        Dest.Jobs -> JobsScreen(s, { j -> vm.push(if (j.state == "completed") Push.Result(j.id) else Push.JobDetail(j.id)) }, { JobActions.delete(it) }, { vm.go(Dest.NewJob) })
        is Push.JobDetail -> JobScreen(s, target.id, JobActionsUi(JobActions::act, { vm.back() }, { vm.push(Push.Result(it)) }, { vm.go(Dest.Logs) }, { vm.go(Dest.NewJob) }))
        is Push.Result -> ResultScreen(s, target.id, { vm.back() }, { vm.go(Dest.NewJob) })
        else -> ComingSoon(target.toString())
    }
}

@Composable
fun ComingSoon(name: String) {
    Column(Modifier.fillMaxSize()) { AppTopBar(name); StateBlock(MsIcons.Timer, name, "Not built yet in this branch.") }
}

@Composable
private fun NewJobHost(vm: AppViewModel, s: SessionState) {
    val w by Workspace.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { Workspace.loadCaps() }
    val actions = remember {
        NewJobActions(
            Workspace::setUrl, Workspace::loadSource, Workspace::clearSource, Workspace::loadFrame, Workspace::preview, Workspace::clearPreview,
            Workspace::setParam, Workspace::resetParams, Workspace::retryCaps, Workspace::savePreset, Workspace::applyPreset, Workspace::renamePreset,
            Workspace::deletePreset, { Workspace.startJob { id -> if (id != null) vm.push(Push.JobDetail(id)) } }, { vm.push(Push.Setup) },
        )
    }
    NewJobScreen(w, s.health?.setupState == "done", actions)
}

@Composable
private fun LogsHost() {
    val id = SessionRepository.state.value.pairing?.id.orEmpty()
    val src = remember(id) {
        LogsSource({ f, before, n -> SessionRepository.logs.page(id, f, before, n) }, { f, out -> SessionRepository.logs.write(id, f, out) }, SessionRepository.logTick)
    }
    var beats by remember { mutableStateOf(SessionRepository.prefs.showHeartbeats) }
    LogsScreen(src, beats) { beats = it; SessionRepository.prefs.showHeartbeats = it }
}
