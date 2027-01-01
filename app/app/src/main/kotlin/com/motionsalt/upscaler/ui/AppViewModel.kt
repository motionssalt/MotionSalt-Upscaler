package com.motionsalt.upscaler.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import com.motionsalt.core.AlertTarget
import com.motionsalt.upscaler.colab.ColabHostManager
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.ui.theme.NavStyle
import com.motionsalt.upscaler.ui.theme.ThemeChoice

enum class Dest { Home, NewJob, Jobs, Logs, Settings }

/** Pushed (full screen) routes above the top-level destinations. */
sealed interface Push {
    data object Setup : Push
    data object SelfTest : Push
    data object Credits : Push
    data class JobDetail(val id: String) : Push
    data class Result(val id: String) : Push
}

/** One navigator: a top-level destination plus a back stack of pushed screens. Back pops pushes, then returns to Home, then exits. */
class AppViewModel(app: Application, private val savedState: SavedStateHandle) : AndroidViewModel(app) {
    private val prefs get() = SessionRepository.prefs
    var theme by mutableStateOf(prefs.theme); private set
    var dynamic by mutableStateOf(prefs.dynamicColor); private set
    var navStyle by mutableStateOf(prefs.navStyle); private set
    var onboarded by mutableStateOf(prefs.onboarded); private set
    var dest by mutableStateOf(savedState.get<String>("destination")?.let { value -> Dest.entries.firstOrNull { it.name == value } } ?: Dest.Home); private set
    private val stack = mutableStateListOf<Push>().apply {
        addAll(savedState.get<ArrayList<String>>("routes").orEmpty().mapNotNull(::decodeRoute))
    }
    val top: Push? get() = stack.lastOrNull()

    fun selectTheme(t: ThemeChoice) { theme = t; prefs.theme = t }
    fun selectDynamic(on: Boolean) { dynamic = on; prefs.dynamicColor = on }
    fun selectNavStyle(style: NavStyle) { navStyle = style; prefs.navStyle = style }
    fun finishOnboarding() { onboarded = true; prefs.onboarded = true }
    fun go(d: Dest) { stack.clear(); dest = d; saveNavigation() }
    fun push(p: Push) { if (top != p) { stack.add(p); saveNavigation() } }
    /** True when the back press was consumed inside the app. */
    fun back(): Boolean = when {
        stack.isNotEmpty() -> { stack.removeAt(stack.lastIndex); saveNavigation(); true }
        dest != Dest.Home -> { go(Dest.Home); true }
        else -> false
    }
    fun reset() = go(Dest.Home)
    fun openTarget(target: AlertTarget) {
        when (target) {
            AlertTarget.Setup -> { go(Dest.Home); push(Push.Setup) }
            is AlertTarget.Result -> { go(Dest.Jobs); push(Push.Result(target.jobId)) }
            is AlertTarget.Log -> go(Dest.Logs)
            AlertTarget.Ended -> reset()
            AlertTarget.ColabHost -> ColabHostManager.showBrowser()
            AlertTarget.ConfirmStop -> SessionRepository.requestStopConfirmation()
        }
    }
    private fun saveNavigation() {
        savedState["destination"] = dest.name
        savedState["routes"] = ArrayList(stack.map { route ->
            when (route) {
                Push.Setup -> "setup"
                Push.SelfTest -> "selftest"
                Push.Credits -> "credits"
                is Push.JobDetail -> "job:${route.id}"
                is Push.Result -> "result:${route.id}"
            }
        })
    }

    private fun decodeRoute(value: String): Push? = when {
        value == "setup" -> Push.Setup
        value == "selftest" -> Push.SelfTest
        value == "credits" -> Push.Credits
        value.startsWith("job:") -> Push.JobDetail(value.removePrefix("job:"))
        value.startsWith("result:") -> Push.Result(value.removePrefix("result:"))
        else -> null
    }
}
