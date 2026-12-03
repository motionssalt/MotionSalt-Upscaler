package com.motionsalt.upscaler.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import java.util.Locale

val LocalSnack = compositionLocalOf { SnackbarHostState() }

/** Expanded layouts keep reading width sensible (design: content max width 640 centred). */
@Composable
fun CenteredColumn(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { Box(Modifier.widthIn(max = 640.dp)) { content() } }
}

@Composable fun isWide(): Boolean = LocalConfiguration.current.screenWidthDp >= 600

fun clipboardText(ctx: Context): String = runCatching {
    ctx.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
}.getOrDefault("")

fun copyToClipboard(ctx: Context, label: String, text: String) {
    runCatching { ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, text)) }
}

fun openUrl(ctx: Context, url: String): Boolean = runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess

fun shareText(ctx: Context, title: String, text: String) {
    runCatching { ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

object Fmt {
    fun bytes(b: Long?): String {
        if (b == null || b < 0) return "–"
        val mb = b / 1048576.0
        return when { b < 1024 -> "$b B"; b < 1048576 -> "%.0f KB".format(Locale.US, b / 1024.0); mb < 1024 -> "%.1f MB".format(Locale.US, mb); else -> "%.2f GB".format(Locale.US, mb / 1024) }
    }
    fun speed(bps: Double?): String? = bps?.takeIf { it > 0 }?.let { "%.1f MB/s".format(Locale.US, it / 1048576.0) }
    fun eta(s: Double?): String? = s?.takeIf { it >= 0 }?.let { v ->
        val t = v.toInt()
        when { t < 60 -> "$t s"; t < 3600 -> "${(t + 30) / 60} min"; else -> "${t / 3600} h ${(t % 3600) / 60} min" }
    }
    fun clock(s: Double?): String {
        val total = (s ?: 0.0).coerceAtLeast(0.0)
        val m = (total / 60).toInt(); val sec = total - m * 60
        return "%d:%05.2f".format(Locale.US, m, sec)
    }
    fun duration(s: Double?): String {
        val t = (s ?: 0.0).toInt().coerceAtLeast(0)
        return if (t >= 3600) "%d:%02d:%02d".format(Locale.US, t / 3600, (t % 3600) / 60, t % 60) else "%d:%02d".format(Locale.US, t / 60, t % 60)
    }
    fun gb(mb: Int): String = "%.0f GB".format(Locale.US, mb / 1024.0)
    fun pct(p: Double?): Int = (p ?: 0.0).toInt().coerceIn(0, 100)
}
