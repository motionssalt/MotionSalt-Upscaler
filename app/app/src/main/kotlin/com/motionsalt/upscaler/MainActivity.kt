package com.motionsalt.upscaler

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.os.Process
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import com.motionsalt.upscaler.colab.ColabHostManager
import java.util.UUID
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
    private var fileResult: ((Array<Uri>?) -> Unit)? = null
    // A result launched by a destroyed Activity cannot be delivered to a newer web chooser.
    private val documentPicker = activityResultRegistry.register(
        "colab-documents-${UUID.randomUUID()}", this, ActivityResultContracts.StartActivityForResult(),
    ) { response ->
        val finish = fileResult
        fileResult = null
        val data = response.data
        val files = if (response.resultCode == Activity.RESULT_OK && data != null) {
            val clip = data.clipData
            val all = if (clip != null) (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
                      else listOfNotNull(data.data)
            all.distinct().filter(::canReadPickerUri).toTypedArray().takeIf { it.isNotEmpty() }
        } else null
        finish?.invoke(files)
    }
    private val launchColabPicker: (Intent, (Array<Uri>?) -> Unit) -> Boolean = { intent, finish ->
        if (fileResult != null || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) false
        else {
            fileResult = finish
            try {
                documentPicker.launch(intent)
                true
            } catch (_: ActivityNotFoundException) {
                fileResult = null
                false
            } catch (_: SecurityException) {
                fileResult = null
                false
            }
        }
    }

    private fun canReadPickerUri(uri: Uri): Boolean {
        val authority = uri.authority ?: return false
        return uri.scheme == "content" &&
            packageManager.resolveContentProvider(authority, 0)?.packageName != packageName &&
            checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
                PackageManager.PERMISSION_GRANTED
    }

    override fun onDestroy() {
        if (ColabHostManager.filePickerLauncher === launchColabPicker) ColabHostManager.filePickerLauncher = null
        val finish = fileResult
        fileResult = null
        finish?.invoke(null)
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val started = SystemClock.uptimeMillis()
        installSplashScreen().setKeepOnScreenCondition {
            SessionRepository.prefs.sessionActive && SessionRepository.state.value.phase == Phase.None && SystemClock.uptimeMillis() - started < 1200
        }
        super.onCreate(savedInstanceState)
        ColabHostManager.filePickerLauncher = launchColabPicker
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
