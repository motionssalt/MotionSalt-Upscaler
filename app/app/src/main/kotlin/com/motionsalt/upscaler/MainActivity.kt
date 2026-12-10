package com.motionsalt.upscaler

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import com.motionsalt.core.AlertTarget
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.data.Workspace
import com.motionsalt.upscaler.ui.AppRoot
import com.motionsalt.upscaler.ui.AppViewModel

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        val started = SystemClock.uptimeMillis()
        installSplashScreen().setKeepOnScreenCondition {
            SessionRepository.prefs.sessionActive && SessionRepository.state.value.phase == Phase.None && SystemClock.uptimeMillis() - started < 1200
        }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (!handleIntent(intent, isNew = false, hasSavedState = savedInstanceState != null)) {
            if (savedInstanceState == null) SessionRepository.restore()
            handleAlertIntent(intent)
        }
        setContent { AppRoot(vm) { lightBars ->
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = lightBars
                isAppearanceLightNavigationBars = lightBars
            }
        } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!handleIntent(intent, isNew = true, hasSavedState = false)) {
            handleAlertIntent(intent)
        }
    }

    private fun handleIntent(intent: Intent?, isNew: Boolean, hasSavedState: Boolean): Boolean {
        if (intent == null) return false
        val data = intent.data
        val incoming = intent.dataString
        if (incoming != null && data?.scheme == "motionsalt-upscaler") {
            vm.reset()
            SessionRepository.connect(incoming, deepLink = true)
            return true
        }
        val presetUri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> data
            Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            else -> null
        }
        if (presetUri != null) {
            if (!isNew && !hasSavedState) SessionRepository.restore()
            Workspace.stageImportUri(this, presetUri)
            return true
        }
        return false
    }

    private fun handleAlertIntent(intent: Intent?) {
        val target = AlertTarget.decode(intent?.getStringExtra(SessionService.EXTRA_ALERT_TARGET)) ?: return
        vm.openTarget(target)
    }
}
