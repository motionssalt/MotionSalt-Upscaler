package com.motionsalt.upscaler.ui

import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.motionsalt.core.s
import com.motionsalt.core.d
import com.motionsalt.upscaler.Api
import com.motionsalt.upscaler.ApiFailure
import com.motionsalt.upscaler.BuildConfig
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.colab.ColabHostManager
import com.motionsalt.upscaler.ui.components.*
import com.motionsalt.upscaler.ui.theme.NavStyle
import com.motionsalt.upscaler.ui.theme.ThemeChoice
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(vm: AppViewModel, s: SessionState, onSelfTest: () -> Unit, onDisconnect: () -> Unit) {
    val bg = rememberBackgroundControls()
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val snack = LocalSnack.current
    var tips by remember { mutableStateOf(false) }
    var storage by remember { mutableStateOf<String?>(null) }
    var cleaning by remember { mutableStateOf(false) }
    val pair = s.pairing
    val cleaned = stringResource(R.string.storage_cleaned)
    val storageFail = stringResource(R.string.storage_failed)
    LaunchedEffect(pair?.id) {
        if (pair != null) runCatching { Api.call(pair, "/storage") }.onSuccess { r ->
            storage = (r.d("disk_free_gb") ?: s.health?.diskFreeGb)?.let { "%.0f".format(it) }
        }
    }
    Column(Modifier.fillMaxSize()) {
        AppTopBar(stringResource(R.string.nav_settings))
        CenteredColumn {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                MsCard {
                    CardTitle(stringResource(R.string.set_appearance))
                    MsSegmented(ThemeChoice.entries.map { it.label }, vm.theme.label, { l -> ThemeChoice.entries.first { it.label == l }.let(vm::selectTheme) })
                    if (Build.VERSION.SDK_INT >= 31) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.set_dynamic), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(R.string.set_dynamic_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(vm.dynamic, vm::selectDynamic)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.set_nav_style), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(R.string.set_nav_style_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        MsSegmented(NavStyle.entries.map { it.label }, vm.navStyle.label, { l ->
                            haptic(androidx.compose.ui.hapticfeedback.HapticFeedbackType.ContextClick)
                            NavStyle.entries.first { it.label == l }.let(vm::selectNavStyle)
                        })
                    }
                }
                MsCard {
                    CardTitle(stringResource(R.string.set_background))
                    BgRow(stringResource(R.string.perm_notifications), bg.notifications, stringResource(R.string.perm_allowed), stringResource(R.string.perm_needed), stringResource(R.string.allow), bg.askNotifications)
                    BgRow(stringResource(R.string.perm_battery), bg.battery, stringResource(R.string.perm_unrestricted), stringResource(R.string.perm_restricted), stringResource(R.string.allow_background), bg.askBattery)
                    BgRow(stringResource(R.string.perm_storage), bg.storageReady, stringResource(R.string.perm_allowed), stringResource(R.string.perm_needed), stringResource(R.string.fix), bg.fixStorage)
                    MsButton(stringResource(R.string.colab_accounts_manage), { ColabHostManager.openAccountsSheet() }, Modifier.fillMaxWidth(), BtnStyle.Tonal)
                    TextButton({ tips = !tips }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.phone_tips)) }
                    if (tips) Text(stringResource(oemTipRes()), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                MsCard {
                    CardTitle(stringResource(R.string.set_save_folder))
                    val folderText = bg.customFolderName?.let { stringResource(R.string.set_save_folder_custom, it) }
                        ?: stringResource(R.string.set_save_folder_default)
                    Text(folderText, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (bg.folderFallbackNotice) {
                        InfoRow(stringResource(R.string.set_save_folder_fallback), tone = Tone.Warning)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MsButton(stringResource(R.string.set_save_folder_change), bg.pickSaveFolder, Modifier.weight(1f), BtnStyle.Tonal, MsIcons.Folder)
                        if (bg.customFolderName != null) {
                            MsButton(stringResource(R.string.set_save_folder_reset), bg.resetSaveFolder, Modifier.weight(1f), BtnStyle.Outlined)
                        }
                    }
                }
                MsCard {
                    CardTitle(stringResource(R.string.set_session))
                    Text(stringResource(R.string.set_connected_to, s.health?.gpu?.name ?: stringResource(R.string.no_gpu_short)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MsButton(stringResource(R.string.run_selftest), onSelfTest, Modifier.weight(1f), BtnStyle.Tonal)
                        MsButton(stringResource(R.string.disconnect), onDisconnect, Modifier.weight(1f), BtnStyle.Tonal, danger = true)
                    }
                }
                MsCard {
                    CardTitle(stringResource(R.string.set_storage))
                    Text(storage?.let { stringResource(R.string.storage_free, it) } ?: stringResource(R.string.storage_unknown), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    MsButton(stringResource(R.string.storage_clean), {
                        val p = pair ?: return@MsButton
                        cleaning = true
                        scope.launch {
                            try { Api.call(p, "/storage", "DELETE", org.json.JSONObject().put("sources", true).put("outputs", false)); snack.showSnackbar(cleaned) }
                            catch (e: ApiFailure) { snack.showSnackbar(storageFail) } finally { cleaning = false }
                        }
                    }, style = BtnStyle.Tonal, loading = cleaning, loadingText = stringResource(R.string.storage_cleaning))
                }
                AboutCard()
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun BgRow(title: String, ok: Boolean, okLabel: String, needLabel: String, action: String, onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        StatusPill(if (ok) okLabel else needLabel, if (ok) Tone.Success else Tone.Warning)
        if (!ok) MsButton(action, onAction, style = BtnStyle.Tonal)
    }
}

@Composable
fun AboutCard() {
    MsCard {
        CardTitle(stringResource(R.string.set_about))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            BrandMark(48)
            Column {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(stringResource(R.string.about_project), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.about_model), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.about_license), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
