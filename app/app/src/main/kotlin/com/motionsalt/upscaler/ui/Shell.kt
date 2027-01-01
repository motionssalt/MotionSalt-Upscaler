package com.motionsalt.upscaler.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircle
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.motionsalt.colabhost.ColabAccount
import com.motionsalt.core.LinkState
import com.motionsalt.upscaler.colab.ColabHostState
import com.motionsalt.core.LinkThresholds
import com.motionsalt.core.tunnelProvider
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.data.JobActions
import com.motionsalt.upscaler.data.SelfTestRunner
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.data.Workspace
import com.motionsalt.upscaler.ui.components.*
import com.motionsalt.upscaler.ui.theme.Ms
import com.motionsalt.upscaler.ui.theme.NavStyle
import kotlinx.coroutines.flow.collect

private class NavItem(val dest: Dest, val label: Int, val icon: ImageVector)

private val ITEMS = listOf(
    NavItem(Dest.Home, R.string.nav_home, Icons.Rounded.Home),
    NavItem(Dest.NewJob, R.string.nav_new_job, Icons.Rounded.AddCircle),
    NavItem(Dest.Jobs, R.string.nav_jobs, MsIcons.History),
    NavItem(Dest.Logs, R.string.nav_logs, MsIcons.Terminal),
    NavItem(Dest.Settings, R.string.nav_settings, Icons.Rounded.Settings),
)

/** The one navigation structure: bottom bar on phones, rail from 600dp; supports Docked and Floating styles; pushed screens hide it. */
@Composable
fun Shell(
    vm: AppViewModel,
    s: SessionState,
    colabHostState: ColabHostState = ColabHostState(),
    onOpenColab: () -> Unit = {},
    onStopColab: () -> Unit = {},
    onSwitchAccount: (ColabAccount) -> Unit = {},
    onManageAccounts: () -> Unit = {},
) {
    val wide = isWide()
    val haptic = rememberHaptics()
    val snack = LocalSnack.current
    val top = vm.top
    PredictiveBackHandler(enabled = top != null || vm.dest != Dest.Home) { gesture ->
        gesture.collect { }
        vm.back()
    }
    val select: (Dest) -> Unit = { haptic(HapticFeedbackType.ContextClick); vm.go(it) }
    val lastMs = s.lastRxMs.takeIf { it > 0L } ?: s.lastOkMs
    val nowMs = if (lastMs > 0L || s.connectedAtMs > 0L) System.currentTimeMillis() else 0L
    val effectiveLink = if (lastMs == 0L && !s.reachable) {
        if (s.failures >= LinkThresholds.ENTER_NO_SIGNAL_FAILURES) LinkState.NoSignal else LinkState.Slow
    } else {
        s.linkState
    }
    val linkUi = ConnectionHealthUi(
        state = effectiveLink,
        sinceUpdateS = if (lastMs == 0L) 0L else ((nowMs - lastMs) / 1000L).coerceAtLeast(0L),
        rttMs = s.lastRttMs,
        provider = tunnelProvider(s.pairing?.url),
        uptimeS = s.serverUptimeS ?: s.connectedAtMs.takeIf { it > 0L }?.let { ((nowMs - it) / 1000L).coerceAtLeast(0L) },
        reconnecting = s.reconnecting,
        onReconnect = SessionRepository::tryReconnect,
    )
    CompositionLocalProvider(LocalConnectionHealth provides linkUi) {
    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets.safeDrawing,
        bottomBar = {
            if (!wide && top == null) {
                AnimatedContent(
                    targetState = vm.navStyle,
                    transitionSpec = {
                        (fadeIn() + scaleIn(initialScale = 0.96f)) togetherWith (fadeOut() + scaleOut(targetScale = 0.96f))
                    },
                    label = "nav_bar_style",
                ) { style ->
                    if (style == NavStyle.Floating) {
                        FloatingNavBar(vm.dest, select)
                    } else {
                        NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLow, tonalElevation = 0.dp) {
                            ITEMS.forEach { i ->
                                NavigationBarItem(
                                    selected = vm.dest == i.dest,
                                    onClick = { select(i.dest) },
                                    icon = { Icon(i.icon, null) },
                                    label = { Text(stringResource(i.label)) },
                                    alwaysShowLabel = true,
                                )
                            }
                        }
                    }
                }
            }
        },
    ) { pad ->
        Row(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad)) {
            if (wide && top == null) {
                AnimatedContent(
                    targetState = vm.navStyle,
                    transitionSpec = {
                        (fadeIn() + scaleIn(initialScale = 0.96f)) togetherWith (fadeOut() + scaleOut(targetScale = 0.96f))
                    },
                    label = "nav_rail_style",
                ) { style ->
                    if (style == NavStyle.Floating) {
                        FloatingNavRail(vm.dest, select)
                    } else {
                        NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
                            ITEMS.forEach { i ->
                                NavigationRailItem(
                                    selected = vm.dest == i.dest,
                                    onClick = { select(i.dest) },
                                    icon = { Icon(i.icon, null) },
                                    label = { Text(stringResource(i.label)) },
                                    alwaysShowLabel = true,
                                )
                            }
                        }
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                Column(Modifier.fillMaxSize()) {
                    if (colabHostState.isSessionActive && !colabHostState.isBrowserVisible) {
                        ColabActiveIndicatorBar(
                            state = colabHostState,
                            onOpenColab = onOpenColab,
                            onStopColab = onStopColab,
                            onSwitchAccount = onSwitchAccount,
                            onManageAccounts = onManageAccounts,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        AnimatedContent(
                            targetState = top ?: vm.dest,
                            transitionSpec = { fadeIn() togetherWith fadeOut() },
                            label = "screen",
                        ) { target ->
                            Screens(vm, s, target) { SessionRepository.requestStopConfirmation() }
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun FloatingNavBar(current: Dest, onSelect: (Dest) -> Unit) {
    val selectedIndex = ITEMS.indexOfFirst { it.dest == current }.coerceAtLeast(0)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .height(64.dp)
                .testTag("floating_nav_bar"),
            shape = RoundedCornerShape(32.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 12.dp,
            tonalElevation = 4.dp,
            border = BorderStroke(1.dp, Ms.colors.heroBorder.copy(alpha = 0.72f)),
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp)
                    .selectableGroup(),
            ) {
                val slotWidth = maxWidth / ITEMS.size
                val indicatorOffset by animateDpAsState(
                    targetValue = slotWidth * selectedIndex,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioLowBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                    label = "floating_bar_pill",
                )
                Box(
                    modifier = Modifier
                        .offset(x = indicatorOffset)
                        .width(slotWidth)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(28.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer).border(1.dp, Ms.colors.heroBorder, RoundedCornerShape(28.dp)),
                )
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ITEMS.forEach { item ->
                        val selected = item.dest == current
                        val iconScale by animateFloatAsState(
                            targetValue = if (selected) 1.12f else 1f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMedium,
                            ),
                            label = "bar_icon_scale_${item.dest.name}",
                        )
                        val tint by animateColorAsState(
                            targetValue = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            label = "bar_tint_${item.dest.name}",
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(28.dp))
                                .testTag("nav_tab_${item.dest.name}")
                                .selectable(
                                    selected = selected,
                                    role = Role.Tab,
                                    onClick = { onSelect(item.dest) },
                                )
                                .padding(horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp).scale(iconScale),
                                tint = tint,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = stringResource(item.label),
                                style = MaterialTheme.typography.labelSmall,
                                color = tint,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingNavRail(current: Dest, onSelect: (Dest) -> Unit) {
    val selectedIndex = ITEMS.indexOfFirst { it.dest == current }.coerceAtLeast(0)
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .padding(start = 12.dp, top = 12.dp, bottom = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .width(80.dp)
                .fillMaxHeight()
                .heightIn(max = 340.dp)
                .testTag("floating_nav_rail"),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shadowElevation = 12.dp,
            tonalElevation = 4.dp,
            border = BorderStroke(1.dp, Ms.colors.heroBorder.copy(alpha = 0.72f)),
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(4.dp)
                    .selectableGroup(),
            ) {
                val slotHeight = maxHeight / ITEMS.size
                val indicatorOffset by animateDpAsState(
                    targetValue = slotHeight * selectedIndex,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioLowBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                    label = "floating_rail_pill",
                )
                Box(
                    modifier = Modifier
                        .offset(y = indicatorOffset)
                        .fillMaxWidth()
                        .height(slotHeight)
                        .clip(RoundedCornerShape(24.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer).border(1.dp, Ms.colors.heroBorder, RoundedCornerShape(24.dp)),
                )
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    ITEMS.forEach { item ->
                        val selected = item.dest == current
                        val iconScale by animateFloatAsState(
                            targetValue = if (selected) 1.12f else 1f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessMedium,
                            ),
                            label = "rail_icon_scale_${item.dest.name}",
                        )
                        val tint by animateColorAsState(
                            targetValue = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                            label = "rail_tint_${item.dest.name}",
                        )
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(24.dp))
                                .testTag("nav_tab_${item.dest.name}")
                                .selectable(
                                    selected = selected,
                                    role = Role.Tab,
                                    onClick = { onSelect(item.dest) },
                                )
                                .padding(horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp).scale(iconScale),
                                tint = tint,
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = stringResource(item.label),
                                style = MaterialTheme.typography.labelSmall,
                                color = tint,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Screens(vm: AppViewModel, s: SessionState, target: Any, askDisconnect: () -> Unit) {
    when (target) {
        Dest.Home -> HomeScreen(s, { vm.push(Push.Setup) }, { vm.go(Dest.NewJob) }, { vm.go(Dest.Logs) }, { vm.push(Push.SelfTest) }, { vm.push(Push.JobDetail(it)) }, askDisconnect)
        Dest.Settings -> SettingsScreen(vm, s, { vm.push(Push.SelfTest) }, askDisconnect) { vm.push(Push.Credits) }
        Push.Credits -> CreditsScreen { vm.back() }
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
    val ctx = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) { Workspace.loadCaps() }
    val actions = remember {
        NewJobActions(
            onUrl = Workspace::setUrl,
            onLoad = Workspace::loadSource,
            onClearSource = Workspace::clearSource,
            onFrame = Workspace::loadFrame,
            onPreview = Workspace::preview,
            onClosePreview = Workspace::clearPreview,
            onParam = Workspace::setParam,
            onResetParams = Workspace::resetParams,
            onRetryCaps = Workspace::retryCaps,
            onSavePreset = Workspace::savePreset,
            onApplyPreset = Workspace::applyPreset,
            onRenamePreset = Workspace::renamePreset,
            onDeletePreset = Workspace::deletePreset,
            onStart = { Workspace.startJob { id -> if (id != null) vm.push(Push.JobDetail(id)) } },
            onOpenSetup = { vm.push(Push.Setup) },
            onUploadUri = { uri -> Workspace.uploadFromUri(ctx, uri) },
            onOpenColabBrowser = com.motionsalt.upscaler.colab.ColabHostManager::openColabOrShowBrowser,
            onLoadColabFiles = Workspace::loadColabFiles,
            onPickColabFile = Workspace::pickColabFile,
            onDeleteColabFile = Workspace::deleteColabFile,
            onImportPresetUri = { uri -> Workspace.stageImportUri(ctx, uri) },
            onExportPresetJson = Workspace::exportPresetJson,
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
