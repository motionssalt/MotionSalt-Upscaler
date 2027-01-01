package com.motionsalt.upscaler.ui

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.motionsalt.core.MediaAccessStatus
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.ui.components.*
import com.motionsalt.upscaler.ui.theme.Ms
import com.motionsalt.upscaler.ui.theme.MsEyebrow
import kotlinx.coroutines.launch

@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val pager = rememberPagerState { 3 }
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptics()
    val bg = rememberBackgroundControls()
    val last = pager.currentPage == 2
    val skipLabel = stringResource(R.string.onb_skip_intro)
    val mc = Ms.colors
    val cs = MaterialTheme.colorScheme

    Scaffold(
        containerColor = cs.background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { pad ->
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(mc.heroGlow, Color.Transparent),
                            center = Offset(size.width * 0.5f, size.height * 0.16f),
                            radius = size.width * 0.95f,
                        ),
                        radius = size.width * 0.95f,
                        center = Offset(size.width * 0.5f, size.height * 0.16f),
                    )
                }
                .padding(pad),
        ) {
            CenteredColumn {
                Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 10.dp)) {
                    Row(
                        Modifier.fillMaxWidth().height(52.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            BrandMark(34)
                            Text("MOTIONSALT", style = MsEyebrow, color = cs.onSurface)
                        }
                        if (!last) {
                            TextButton(onDone, Modifier.semantics { contentDescription = skipLabel }) {
                                Text(stringResource(R.string.onb_skip), color = cs.onSurfaceVariant)
                            }
                        }
                    }

                    HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { page ->
                        Column(
                            Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
                        ) {
                            when (page) {
                                0 -> MsIllustration(IllustrationKind.UpscaleFrame, size = 164.dp, accent = cs.primary)
                                1 -> MsIllustration(IllustrationKind.ConnectionNode, size = 164.dp, accent = cs.primary)
                                else -> MsIllustration(IllustrationKind.CheckShield, size = 84.dp, accent = mc.success)
                            }
                            Text(
                                stringResource(
                                    when (page) {
                                        0 -> R.string.onb1_title
                                        1 -> R.string.onb2_title
                                        else -> R.string.onb3_title
                                    },
                                ),
                                modifier = Modifier.semantics { heading() },
                                style = MaterialTheme.typography.headlineMedium,
                                textAlign = TextAlign.Center,
                                color = cs.onSurface,
                            )
                            if (page < 2) {
                                Text(
                                    stringResource(if (page == 0) R.string.onb1_body else R.string.onb2_body),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = cs.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                )
                                if (page == 1) {
                                    MsCard(padding = 16.dp, container = cs.surfaceContainerLow) {
                                        NumberedStep(1, stringResource(R.string.step_open))
                                        NumberedStep(2, stringResource(R.string.step_run))
                                        NumberedStep(3, stringResource(R.string.step_tap))
                                    }
                                }
                            } else {
                                Column(
                                    Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    PermissionRow(
                                        stringResource(R.string.perm_notifications),
                                        bg.notifications,
                                        stringResource(R.string.perm_allowed),
                                        stringResource(R.string.perm_needed),
                                        stringResource(R.string.allow_notifications),
                                        bg.askNotifications,
                                    )
                                    PermissionRow(
                                        stringResource(R.string.perm_battery),
                                        bg.battery,
                                        stringResource(R.string.perm_unrestricted),
                                        stringResource(R.string.perm_recommended),
                                        stringResource(R.string.allow_background),
                                        bg.askBattery,
                                    )
                                    val mediaNeed = stringResource(if (bg.mediaAccess == MediaAccessStatus.Limited) R.string.perm_limited else R.string.perm_needed)
                                    PermissionRow(
                                        stringResource(bg.mediaLabelRes),
                                        bg.mediaAccess == MediaAccessStatus.Granted,
                                        stringResource(R.string.perm_allowed),
                                        mediaNeed,
                                        stringResource(R.string.allow_storage),
                                        bg.fixMediaAccess,
                                    )
                                    Text(
                                        stringResource(R.string.perm_storage_hint),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                    Text(
                                        stringResource(oemTipRes()),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    val pageLabel = stringResource(R.string.onb_page_of, pager.currentPage + 1, 3)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 14.dp)
                            .semantics(mergeDescendants = true) { contentDescription = pageLabel },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        repeat(3) { i ->
                            val on = pager.currentPage == i
                            val width by if (Ms.reducedMotion) remember(on) { mutableStateOf(if (on) 28.dp else 8.dp) }
                            else animateDpAsState(
                                if (on) 28.dp else 8.dp,
                                spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow),
                                label = "onb_dot",
                            )
                            Box(
                                Modifier
                                    .padding(horizontal = 4.dp)
                                    .size(width, 7.dp)
                                    .clip(CircleShape)
                                    .background(if (on) cs.primary else cs.outlineVariant),
                            )
                        }
                    }

                    MsButton(
                        stringResource(if (last) R.string.onb_get_started else R.string.onb_next),
                        {
                            if (last) {
                                haptic(HapticFeedbackType.Confirm)
                                onDone()
                            } else {
                                haptic(HapticFeedbackType.ContextClick)
                                scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                            }
                        },
                        Modifier.fillMaxWidth(),
                        large = true,
                    )
                    if (last) {
                        TextButton(onDone, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text(stringResource(R.string.onb_skip_for_now), color = cs.onSurfaceVariant)
                        }
                    } else {
                        Spacer(Modifier.height(48.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    ok: Boolean,
    okLabel: String,
    needLabel: String,
    action: String,
    onAction: () -> Unit,
) {
    MsCard(padding = 16.dp, cornerRadius = 18.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            StatusPill(if (ok) okLabel else needLabel, if (ok) Tone.Success else Tone.Warning)
        }
        if (!ok) MsButton(action, onAction, Modifier.fillMaxWidth(), BtnStyle.Tonal)
    }
}
