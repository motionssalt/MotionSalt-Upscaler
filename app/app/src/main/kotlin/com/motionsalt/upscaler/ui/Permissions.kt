package com.motionsalt.upscaler.ui

import android.Manifest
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
import com.motionsalt.upscaler.R

fun notificationsAllowed(ctx: Context) = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
fun batteryExempt(ctx: Context) = ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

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

class BackgroundControls(val notifications: Boolean, val battery: Boolean, val askNotifications: () -> Unit, val askBattery: () -> Unit)

/** Live permission state (re-read on resume) plus launchers; shared by onboarding and settings. */
@Composable
fun rememberBackgroundControls(): BackgroundControls {
    val ctx = LocalContext.current
    var notif by remember { mutableStateOf(notificationsAllowed(ctx)) }
    var battery by remember { mutableStateOf(batteryExempt(ctx)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { notif = notificationsAllowed(ctx); battery = batteryExempt(ctx) }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notif = it }
    val batteryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { battery = batteryExempt(ctx) }
    return BackgroundControls(
        notif, battery,
        askNotifications = { if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
        askBattery = {
            runCatching { batteryLauncher.launch(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))) }
                .onFailure { runCatching { batteryLauncher.launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } }
        },
    )
}
