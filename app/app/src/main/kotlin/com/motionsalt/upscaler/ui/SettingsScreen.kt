package com.motionsalt.upscaler.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.motionsalt.core.MediaAccessStatus
import com.motionsalt.core.d
import com.motionsalt.upscaler.Api
import com.motionsalt.upscaler.ApiFailure
import com.motionsalt.upscaler.BuildConfig
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.colab.ColabHostManager
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.ui.components.*
import com.motionsalt.upscaler.ui.theme.Ms
import com.motionsalt.upscaler.ui.theme.MsMonoSmall
import com.motionsalt.upscaler.ui.theme.NavStyle
import com.motionsalt.upscaler.ui.theme.ThemeChoice
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(
    vm: AppViewModel,
    s: SessionState,
    onSelfTest: () -> Unit,
    onDisconnect: () -> Unit,
    onCredits: () -> Unit = {},
) {
    val bg = rememberBackgroundControls()
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val snack = LocalSnack.current
    val cs = MaterialTheme.colorScheme
    var tips by remember { mutableStateOf(false) }
    var storage by remember { mutableStateOf<String?>(null) }
    var cleaning by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    val pair = s.pairing
    val cleaned = stringResource(R.string.storage_cleaned)
    val storageFail = stringResource(R.string.storage_failed)

    LaunchedEffect(pair?.id) {
        if (pair != null) {
            runCatching { Api.call(pair, "/storage") }.onSuccess { r ->
                storage = (r.d("disk_free_gb") ?: s.health?.diskFreeGb)?.let { "%.0f".format(it) }
            }
        }
    }

    val q = query.trim().lowercase()
    fun matches(vararg keys: String) = q.isEmpty() || keys.any { it.lowercase().contains(q) }

    Column(Modifier.fillMaxSize().background(cs.background)) {
        AppTopBar(stringResource(R.string.nav_settings))
        CenteredColumn {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FieldCard(
                    value = query,
                    onValueChange = { query = it },
                    label = stringResource(R.string.settings_search),
                    leading = Icons.Rounded.Search,
                    modifier = Modifier.testTag("settings_search"),
                )

                if (matches("appearance", "theme", "dark", "light", "system", "dynamic", "nav", "docked", "floating")) {
                    SectionHeader("APPEARANCE")
                    MsCard {
                        CardTitle(stringResource(R.string.set_appearance))
                        MsSegmented(
                            ThemeChoice.entries.map { it.label },
                            vm.theme.label,
                            { l -> ThemeChoice.entries.first { it.label == l }.let(vm::selectTheme) },
                        )
                        if (Build.VERSION.SDK_INT >= 31) {
                            HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.4f))
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.set_dynamic), style = MaterialTheme.typography.bodyLarge)
                                    Text(stringResource(R.string.set_dynamic_hint), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                                }
                                Switch(vm.dynamic, vm::selectDynamic)
                            }
                        }
                        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.4f))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(stringResource(R.string.set_nav_style), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(R.string.set_nav_style_hint), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            MsSegmented(
                                NavStyle.entries.map { it.label },
                                vm.navStyle.label,
                                { l ->
                                    haptic(HapticFeedbackType.ContextClick)
                                    NavStyle.entries.first { it.label == l }.let(vm::selectNavStyle)
                                },
                            )
                        }
                    }
                }

                if (matches("background", "notifications", "battery", "storage", "media", "permissions", "colab", "account")) {
                    SectionHeader("SYSTEM & ACCESS")
                    MsCard {
                        CardTitle(stringResource(R.string.set_background))
                        BgRow(stringResource(R.string.perm_notifications), bg.notifications, stringResource(R.string.perm_allowed), stringResource(R.string.perm_needed), stringResource(R.string.allow), bg.askNotifications)
                        BgRow(stringResource(R.string.perm_battery), bg.battery, stringResource(R.string.perm_unrestricted), stringResource(R.string.perm_restricted), stringResource(R.string.allow_background), bg.askBattery)
                        val mediaNeedLabel = stringResource(
                            if (bg.mediaAccess == MediaAccessStatus.Limited) R.string.perm_limited else R.string.perm_needed,
                        )
                        BgRow(
                            stringResource(bg.mediaLabelRes),
                            bg.mediaAccess == MediaAccessStatus.Granted,
                            stringResource(R.string.perm_allowed),
                            mediaNeedLabel,
                            stringResource(R.string.fix),
                            bg.fixMediaAccess,
                        )
                        MsButton(stringResource(R.string.colab_accounts_manage), { ColabHostManager.openAccountsSheet() }, Modifier.fillMaxWidth(), BtnStyle.Tonal)
                        TextButton({ tips = !tips }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.phone_tips)) }
                        if (tips) Text(stringResource(oemTipRes()), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                    }
                }

                if (matches("save", "folder", "storage", "clean", "disk")) {
                    SectionHeader("STORAGE & OUTPUT")
                    MsCard {
                        CardTitle(stringResource(R.string.set_save_folder))
                        Text(stringResource(R.string.set_save_folder_default), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                    }
                    MsCard {
                        CardTitle(stringResource(R.string.set_storage))
                        Text(
                            storage?.let { stringResource(R.string.storage_free, it) } ?: stringResource(R.string.storage_unknown),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                        MsButton(
                            stringResource(R.string.storage_clean),
                            {
                                val p = pair ?: return@MsButton
                                cleaning = true
                                scope.launch {
                                    try {
                                        Api.call(p, "/storage", "DELETE", org.json.JSONObject().put("sources", true).put("outputs", false))
                                        snack.showSnackbar(cleaned)
                                    } catch (e: ApiFailure) {
                                        snack.showSnackbar(storageFail)
                                    } finally {
                                        cleaning = false
                                    }
                                }
                            },
                            style = BtnStyle.Tonal,
                            loading = cleaning,
                            loadingText = stringResource(R.string.storage_cleaning),
                        )
                    }
                }

                if (matches("session", "gpu", "self", "test", "disconnect", "speed", "benchmark")) {
                    SectionHeader("SESSION & DIAGNOSTICS")
                    MsCard {
                        CardTitle(stringResource(R.string.set_session))
                        Text(
                            stringResource(R.string.set_connected_to, s.health?.gpu?.name ?: stringResource(R.string.no_gpu_short)),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MsButton(stringResource(R.string.run_selftest), onSelfTest, Modifier.weight(1f), BtnStyle.Tonal)
                            MsButton(stringResource(R.string.disconnect), onDisconnect, Modifier.weight(1f), BtnStyle.Outlined, danger = true)
                        }
                    }
                    BenchmarkCard(pair)
                }

                if (matches("credits", "kzm", "about", "version", "license", "model")) {
                    SectionHeader("CREDITS & ABOUT")
                    MsButton(
                        stringResource(R.string.credits_title),
                        onCredits,
                        Modifier.fillMaxWidth().testTag("open_credits"),
                        BtnStyle.Tonal,
                        MsIcons.OpenInNew,
                    )
                    AboutCard(onCredits)
                }

                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun BgRow(title: String, ok: Boolean, okLabel: String, needLabel: String, action: String, onAction: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        StatusPill(if (ok) okLabel else needLabel, if (ok) Tone.Success else Tone.Warning)
        if (!ok) MsButton(action, onAction, style = BtnStyle.Tonal)
    }
}

@Composable
fun AboutCard(onCredits: () -> Unit = {}) {
    val cs = MaterialTheme.colorScheme
    val mc = Ms.colors
    MsCard {
        CardTitle(stringResource(R.string.set_about))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            BrandMark(52)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium)
                Box(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(cs.primaryContainer.copy(alpha = 0.7f))
                        .border(1.dp, mc.heroBorder, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        stringResource(R.string.about_version, BuildConfig.VERSION_NAME),
                        style = MsMonoSmall,
                        color = cs.onPrimaryContainer,
                    )
                }
            }
        }
        Text(stringResource(R.string.about_project), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.about_model), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
        Text(stringResource(R.string.about_license), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        MsButton(stringResource(R.string.about_credits_link), onCredits, style = BtnStyle.Text)
    }
}
