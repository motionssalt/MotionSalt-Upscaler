package com.motionsalt.upscaler.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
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
import com.motionsalt.core.MediaAccessStatus
import com.motionsalt.core.SavePolicy
import com.motionsalt.core.StorageReadiness
import com.motionsalt.upscaler.Downloads
import com.motionsalt.upscaler.R

fun notificationsAllowed(ctx: Context): Boolean {
    val enabled = runCatching { ctx.getSystemService(NotificationManager::class.java).areNotificationsEnabled() }.getOrDefault(true)
    val postGranted = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    return enabled && postGranted
}

fun batteryExempt(ctx: Context): Boolean =
    ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

fun openAppPermissionsSettings(ctx: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { ctx.startActivity(intent) }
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
    val mediaAccess: MediaAccessStatus,
    val storageReady: Boolean,
    val askNotifications: () -> Unit,
    val askBattery: () -> Unit,
    val fixMediaAccess: () -> Unit,
    val requestMediaAccessIfNeeded: (onProceed: () -> Unit) -> Unit,
) {
    val mediaLabelRes: Int
        get() = when {
            Build.VERSION.SDK_INT >= 33 -> R.string.perm_media_photos_videos
            Build.VERSION.SDK_INT >= 29 -> R.string.perm_files_media
            else -> R.string.perm_storage
        }
}

/** Live permission & storage state (re-read on resume) plus launchers; shared by onboarding, settings, and downloads/uploads. */
@Composable
fun rememberBackgroundControls(): BackgroundControls {
    val ctx = LocalContext.current
    var notif by remember { mutableStateOf(notificationsAllowed(ctx)) }
    var battery by remember { mutableStateOf(batteryExempt(ctx)) }
    var mediaAccess by remember { mutableStateOf(Downloads.mediaAccessStatus(ctx)) }
    var storageReady by remember { mutableStateOf(Downloads.currentReadiness(ctx) is StorageReadiness.Ready) }
    var askedNotifOnce by remember { mutableStateOf(false) }
    var askedMediaOnce by remember { mutableStateOf(false) }
    var mediaLaunchAtMs by remember { mutableStateOf(0L) }
    var pendingProceed by remember { mutableStateOf<(() -> Unit)?>(null) }

    fun refresh() {
        notif = notificationsAllowed(ctx)
        battery = batteryExempt(ctx)
        mediaAccess = Downloads.mediaAccessStatus(ctx)
        storageReady = Downloads.currentReadiness(ctx) is StorageReadiness.Ready
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }

    val settingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) askedNotifOnce = true
        refresh()
    }
    val batteryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh() }
    val mediaLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        askedMediaOnce = true
        refresh()
        val cb = pendingProceed
        pendingProceed = null
        val elapsed = System.currentTimeMillis() - mediaLaunchAtMs
        if (cb == null && Downloads.mediaAccessStatus(ctx) == MediaAccessStatus.Denied && elapsed in 0..300) {
            runCatching {
                settingsLauncher.launch(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)),
                )
            }
            return@rememberLauncherForActivityResult
        }
        if (cb != null && (Build.VERSION.SDK_INT >= 29 || Downloads.currentReadiness(ctx) is StorageReadiness.Ready)) {
            cb()
        }
    }

    fun launchMediaRequest() {
        mediaLaunchAtMs = System.currentTimeMillis()
        val perms = SavePolicy.requiredPermissionsForApi(Build.VERSION.SDK_INT).toTypedArray()
        mediaLauncher.launch(perms)
    }

    return BackgroundControls(
        notifications = notif,
        battery = battery,
        mediaAccess = mediaAccess,
        storageReady = storageReady,
        askNotifications = {
            if (Build.VERSION.SDK_INT >= 33 && !askedNotifOnce &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                askedNotifOnce = true
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                runCatching { settingsLauncher.launch(intent) }
                    .onFailure {
                        runCatching {
                            settingsLauncher.launch(
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)),
                            )
                        }
                    }
            }
        },
        askBattery = {
            runCatching { batteryLauncher.launch(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))) }
                .onFailure { runCatching { batteryLauncher.launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } }
        },
        fixMediaAccess = {
            if (!askedMediaOnce) {
                askedMediaOnce = true
                launchMediaRequest()
            } else {
                runCatching {
                    settingsLauncher.launch(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)),
                    )
                }
            }
        },
        requestMediaAccessIfNeeded = { onProceed ->
            val current = Downloads.mediaAccessStatus(ctx)
            if (current == MediaAccessStatus.Granted || (Build.VERSION.SDK_INT >= 29 && askedMediaOnce)) {
                onProceed()
            } else {
                askedMediaOnce = true
                pendingProceed = onProceed
                launchMediaRequest()
            }
        },
    )
}
