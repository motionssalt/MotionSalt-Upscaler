package com.motionsalt.upscaler.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.DocumentsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.motionsalt.core.StorageReadiness
import com.motionsalt.upscaler.Downloads
import com.motionsalt.upscaler.R

fun notificationsAllowed(ctx: Context) = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
fun batteryExempt(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

fun readableFolderLabel(ctx: Context, uriString: String?): String? {
    if (uriString.isNullOrBlank()) return null
    return runCatching {
        val uri = Uri.parse(uriString)
        val docId = DocumentsContract.getTreeDocumentId(uri)
        docId.substringAfterLast(':').ifBlank { docId }
    }.getOrNull() ?: uriString
}

/** Vendor-specific advice string resource (HiOS/XOS first: that is the author's phone). */
fun oemTipRes(manufacturer: String = Build.MANUFACTURER): Int {
    val v = manufacturer.lowercase()
    return when {
        v.contains("tecno") || v.contains("infinix") || v.contains("itel") -> R.string.oem_hios
        v.contains("samsung") -> R.string.oem_samsung
        v.contains("xiaomi") || v.contains("redmi") || v.contains("poco") -> R.string.oem_xiaomi
        v.contains("huawei") || v.contains("honor") -> R.string.oem_huawei
        v.contains("oppo") || v.contains("vivo") || v.contains("realme") || v.contains("oneplus") -> R.string.oem_oppo
        else -> R.string.oem_generic
    }
}

class BackgroundControls(
    val notifications: Boolean,
    val battery: Boolean,
    val storageReady: Boolean,
    val customFolderName: String?,
    val folderFallbackNotice: Boolean,
    val askNotifications: () -> Unit,
    val askBattery: () -> Unit,
    val fixStorage: () -> Unit,
    val pickSaveFolder: () -> Unit,
    val resetSaveFolder: () -> Unit,
)

/** Live permission & storage state (re-read on resume) plus launchers; shared by onboarding, settings, and downloads. */
@Composable
fun rememberBackgroundControls(): BackgroundControls {
    val ctx = LocalContext.current
    var notif by remember { mutableStateOf(notificationsAllowed(ctx)) }
    var battery by remember { mutableStateOf(batteryExempt(ctx)) }
    var storageReady by remember { mutableStateOf(Downloads.currentReadiness(ctx) is StorageReadiness.Ready) }
    var customFolder by remember { mutableStateOf(readableFolderLabel(ctx, Downloads.savedFolderUri(ctx))) }
    var fallbackNotice by remember { mutableStateOf(Downloads.fallbackNotice(ctx)) }
    var askedStorageOnce by remember { mutableStateOf(false) }

    fun refresh() {
        notif = notificationsAllowed(ctx)
        battery = batteryExempt(ctx)
        storageReady = Downloads.currentReadiness(ctx) is StorageReadiness.Ready
        customFolder = readableFolderLabel(ctx, Downloads.savedFolderUri(ctx))
        fallbackNotice = Downloads.fallbackNotice(ctx)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notif = it }
    val batteryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { battery = batteryExempt(ctx) }
    val settingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    val storageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        storageReady = granted || Downloads.currentReadiness(ctx) is StorageReadiness.Ready
        if (!granted) askedStorageOnce = true
    }
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { Downloads.folder(ctx, uri) }
        }
        refresh()
    }

    return BackgroundControls(
        notifications = notif,
        battery = battery,
        storageReady = storageReady,
        customFolderName = customFolder,
        folderFallbackNotice = fallbackNotice,
        askNotifications = { if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
        askBattery = {
            runCatching { batteryLauncher.launch(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))) }
                .onFailure { runCatching { batteryLauncher.launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } }
        },
        fixStorage = {
            if (Build.VERSION.SDK_INT < 29 && !askedStorageOnce) {
                storageLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else if (Build.VERSION.SDK_INT < 29) {
                runCatching {
                    settingsLauncher.launch(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
                    )
                }
            }
        },
        pickSaveFolder = { runCatching { folderLauncher.launch(null) } },
        resetSaveFolder = {
            Downloads.clearFolder(ctx)
            refresh()
        },
    )
}
