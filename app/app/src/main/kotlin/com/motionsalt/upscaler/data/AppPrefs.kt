package com.motionsalt.upscaler.data

import android.content.Context
import android.content.SharedPreferences
import com.motionsalt.upscaler.ui.theme.NavStyle
import com.motionsalt.upscaler.ui.theme.ThemeChoice

/** Single place for small persisted values. File name kept from earlier versions so a saved session survives the update. */
class AppPrefs(ctx: Context) {
    val sp: SharedPreferences = ctx.getSharedPreferences("msu_private", 0)
    var lastCode: String? get() = sp.getString("last_code", null); set(v) { sp.edit().putString("last_code", v).apply() }
    /** True from connect until an explicit disconnect or session end; lets the service re-attach after a process restart. */
    var sessionActive: Boolean get() = sp.getBoolean("session_active", false); set(v) { sp.edit().putBoolean("session_active", v).apply() }
    var onboarded: Boolean get() = sp.getBoolean("onboarded", false); set(v) { sp.edit().putBoolean("onboarded", v).apply() }
    var theme: ThemeChoice get() = runCatching { ThemeChoice.valueOf(sp.getString("theme", "Dark") ?: "Dark") }.getOrDefault(ThemeChoice.Dark); set(v) { sp.edit().putString("theme", v.name).apply() }
    var dynamicColor: Boolean get() = sp.getBoolean("dynamic", false); set(v) { sp.edit().putBoolean("dynamic", v).apply() }
    var navStyle: NavStyle get() = runCatching { NavStyle.valueOf(sp.getString("nav_style", "Docked") ?: "Docked") }.getOrDefault(NavStyle.Docked); set(v) { sp.edit().putString("nav_style", v.name).apply() }
    var showHeartbeats: Boolean get() = sp.getBoolean("show_heartbeats", false); set(v) { sp.edit().putBoolean("show_heartbeats", v).apply() }
    var notifyLedger: String? get() = sp.getString("notify_ledger", null); set(v) { sp.edit().putString("notify_ledger", v).apply() }
    var colabPrivacyAccepted: Boolean get() = sp.getBoolean("colab_privacy_accepted", false); set(v) { sp.edit().putBoolean("colab_privacy_accepted", v).apply() }
    fun selectedJob(session: String): String? = sp.getString("job:$session", null)
    fun selectJob(session: String, id: String?) { sp.edit().putString("job:$session", id).apply() }
}
