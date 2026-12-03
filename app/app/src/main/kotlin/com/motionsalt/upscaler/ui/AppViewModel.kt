package com.motionsalt.upscaler.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.ui.theme.ThemeChoice

enum class Dest { Home, NewJob, Jobs, Logs, Settings }

/** Pushed (full screen) routes above the top-level destinations. */
sealed interface Push {
    data object Setup : Push
    data object SelfTest : Push
    data class JobDetail(val id: String) : Push
    data class Result(val id: String) : Push
}

/** One navigator: a top-level destination plus a back stack of pushed screens. Back pops pushes, then returns to Home, then exits. */
class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs get() = SessionRepository.prefs
    var theme by mutableStateOf(prefs.theme); private set
    var dynamic by mutableStateOf(prefs.dynamicColor); private set
    var onboarded by mutableStateOf(prefs.onboarded); private set
    var dest by mutableStateOf(Dest.Home); private set
    val stack = mutableStateListOf<Push>()
    val top: Push? get() = stack.lastOrNull()

    fun selectTheme(t: ThemeChoice) { theme = t; prefs.theme = t }
    fun selectDynamic(on: Boolean) { dynamic = on; prefs.dynamicColor = on }
    fun finishOnboarding() { onboarded = true; prefs.onboarded = true }
    fun go(d: Dest) { stack.clear(); dest = d }
    fun push(p: Push) { if (top != p) stack.add(p) }
    /** True when the back press was consumed inside the app. */
    fun back(): Boolean = when {
        stack.isNotEmpty() -> { stack.removeAt(stack.lastIndex); true }
        dest != Dest.Home -> { dest = Dest.Home; true }
        else -> false
    }
    fun reset() { stack.clear(); dest = Dest.Home }
}
