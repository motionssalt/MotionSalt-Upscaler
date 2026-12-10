package com.motionsalt.upscaler.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import kotlinx.coroutines.launch

@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val pager = rememberPagerState { 3 }
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptics()
    val bg = rememberBackgroundControls()
    val last = pager.currentPage == 2
    val skipLabel = stringResource(R.string.onb_skip_intro)
    Scaffold(containerColor = MaterialTheme.colorScheme.surface, contentWindowInsets = WindowInsets.safeDrawing) { pad ->
        CenteredColumn(Modifier.padding(pad)) {
            Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    if (!last) TextButton(onDone, Modifier.semantics { contentDescription = skipLabel }) { Text(stringResource(R.string.onb_skip)) }
                }
                HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { page ->
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
                        Box(Modifier.size(160.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                            Icon(when (page) { 0 -> MsIcons.Brand; 1 -> MsIcons.Link; else -> MsIcons.Bolt }, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                        }
                        Text(stringResource(when (page) { 0 -> R.string.onb1_title; 1 -> R.string.onb2_title; else -> R.string.onb3_title }), modifier = Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                        if (page < 2) Text(stringResource(if (page == 0) R.string.onb1_body else R.string.onb2_body), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                        else Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            PermissionRow(stringResource(R.string.perm_notifications), bg.notifications, stringResource(R.string.perm_allowed), stringResource(R.string.perm_needed), stringResource(R.string.allow_notifications), bg.askNotifications)
                            PermissionRow(stringResource(R.string.perm_battery), bg.battery, stringResource(R.string.perm_unrestricted), stringResource(R.string.perm_recommended), stringResource(R.string.allow_background), bg.askBattery)
                            val mediaNeed = stringResource(if (bg.mediaAccess == MediaAccessStatus.Limited) R.string.perm_limited else R.string.perm_needed)
                            PermissionRow(stringResource(bg.mediaLabelRes), bg.mediaAccess == MediaAccessStatus.Granted, stringResource(R.string.perm_allowed), mediaNeed, stringResource(R.string.allow_storage), bg.fixMediaAccess)
                            Text(stringResource(R.string.perm_storage_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(stringResource(oemTipRes()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                val pageLabel = stringResource(R.string.onb_page_of, pager.currentPage + 1, 3)
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics(mergeDescendants = true) { contentDescription = pageLabel }, horizontalArrangement = Arrangement.Center) {
                    repeat(3) { i ->
                        val on = pager.currentPage == i
                        Box(Modifier.padding(4.dp).size(if (on) 24.dp else 8.dp, 8.dp).clip(CircleShape).background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant))
                    }
                }
                MsButton(stringResource(if (last) R.string.onb_get_started else R.string.onb_next), {
                    if (last) { haptic(HapticFeedbackType.Confirm); onDone() } else scope.launch { pager.animateScrollToPage(pager.currentPage + 1) }
                }, Modifier.fillMaxWidth(), large = true)
                if (last) TextButton(onDone, Modifier.fillMaxWidth()) { Text(stringResource(R.string.onb_skip_for_now)) } else Spacer(Modifier.height(48.dp))
            }
        }
    }
}

@Composable
private fun PermissionRow(title: String, ok: Boolean, okLabel: String, needLabel: String, action: String, onAction: () -> Unit) {
    MsCard(padding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            StatusPill(if (ok) okLabel else needLabel, if (ok) Tone.Success else Tone.Warning)
        }
        if (!ok) MsButton(action, onAction, Modifier.fillMaxWidth(), BtnStyle.Tonal)
    }
}
