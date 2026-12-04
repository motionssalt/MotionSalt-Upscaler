package com.motionsalt.upscaler

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.view.WindowCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionRepository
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
        val incoming = intent?.dataString
        if (incoming != null) { vm.reset(); SessionRepository.connect(incoming, deepLink = true) }
        else if (savedInstanceState == null) SessionRepository.restore()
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
        intent.dataString?.let { vm.reset(); SessionRepository.connect(it, deepLink = true) }
    }
}
