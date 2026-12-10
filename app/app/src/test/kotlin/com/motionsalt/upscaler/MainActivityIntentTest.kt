package com.motionsalt.upscaler

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.motionsalt.core.AlertTarget
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.core.PRESET_FILE_EXTENSION
import com.motionsalt.core.PresetImportResult
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.data.Workspace
import java.io.File
import org.robolectric.Shadows.shadowOf
import com.motionsalt.upscaler.ui.AppViewModel
import com.motionsalt.upscaler.ui.Dest
import com.motionsalt.upscaler.ui.Push
import java.util.Base64
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = MsuApp::class)
class MainActivityIntentTest {
    @Test
    fun onNewIntentDeepLinkResetsNavStackAndStartsConnecting() {
        val app = ApplicationProvider.getApplicationContext<MsuApp>()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        try {
            SessionRepository.allowInsecure = true
            SessionRepository.startService = false
            val vm = ViewModelProvider(activity)[AppViewModel::class.java]
            vm.go(Dest.Jobs)
            vm.push(Push.Setup)
            assertEquals(Push.Setup, vm.top)

            val pair = """{"v":1,"url":"http://127.0.0.1:9","token":"t","id":"dl"}"""
            val code = "MSU1." + Base64.getUrlEncoder().withoutPadding().encodeToString(pair.toByteArray())
            val deepLink = Intent(Intent.ACTION_VIEW, Uri.parse("motionsalt-upscaler://connect?code=$code"), app, MainActivity::class.java)
            controller.newIntent(deepLink)

            assertNull(vm.top)
            assertEquals(Dest.Home, vm.dest)
            assertTrue(SessionRepository.state.value.fromDeepLink)
            assertEquals(Phase.Connecting, SessionRepository.state.value.phase)
        } finally {
            SessionRepository.disconnect()
            SessionRepository.toConnect()
            SessionRepository.allowInsecure = false
            SessionRepository.startService = true
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun notificationIntentsNavigateToMatchingScreens() {
        val app = ApplicationProvider.getApplicationContext<MsuApp>()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        try {
            val vm = ViewModelProvider(activity)[AppViewModel::class.java]
            val jid = "0123456789abcdef"

            controller.newIntent(Intent(app, MainActivity::class.java).putExtra(SessionService.EXTRA_ALERT_TARGET, AlertTarget.Setup.encode()))
            assertEquals(Dest.Home, vm.dest)
            assertEquals(Push.Setup, vm.top)

            controller.newIntent(Intent(app, MainActivity::class.java).putExtra(SessionService.EXTRA_ALERT_TARGET, AlertTarget.Result(jid).encode()))
            assertEquals(Dest.Jobs, vm.dest)
            assertEquals(Push.Result(jid), vm.top)

            controller.newIntent(Intent(app, MainActivity::class.java).putExtra(SessionService.EXTRA_ALERT_TARGET, AlertTarget.Log(jid).encode()))
            assertEquals(Dest.Logs, vm.dest)
            assertNull(vm.top)

            controller.newIntent(Intent(app, MainActivity::class.java).putExtra(SessionService.EXTRA_ALERT_TARGET, AlertTarget.Ended.encode()))
            assertEquals(Dest.Home, vm.dest)
            assertNull(vm.top)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun openPresetViewIntentStagesPreviewWithoutTriggeringConnect() {
        val app = ApplicationProvider.getApplicationContext<MsuApp>()
        SessionRepository.prefs.onboarded = true
        val f = File(app.cacheDir, "incoming_test.$PRESET_FILE_EXTENSION")
        f.writeText(
            """{
                "format":"motionsalt.preset",
                "format_version":2,
                "name":"Incoming Anime",
                "settings":{"scale":"2x","sharpen":55,"multipass":true}
            }""",
        )
        val viewIntent = Intent(Intent.ACTION_VIEW, Uri.fromFile(f), app, MainActivity::class.java).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
        }
        val controller = Robolectric.buildActivity(MainActivity::class.java, viewIntent).setup()
        try {
            val deadline = System.currentTimeMillis() + 3000
            while (Workspace.state.value.pendingPresetImport == null && System.currentTimeMillis() < deadline) {
                shadowOf(app.mainLooper).idle()
                Thread.sleep(20)
            }
            assertEquals(Phase.None, SessionRepository.state.value.phase)
            assertNull(SessionRepository.state.value.issue)
            val staged = Workspace.state.value.pendingPresetImport
            assertTrue(staged is PresetImportResult.Valid)
            assertEquals("Incoming Anime", (staged as PresetImportResult.Valid).preset.name)
            assertEquals(55, staged.preset.settings.getInt("sharpen"))
        } finally {
            Workspace.reset()
            SessionRepository.disconnect()
            SessionRepository.toConnect()
            SessionRepository.prefs.sp.edit().clear().commit()
            controller.pause().stop().destroy()
            shadowOf(app.mainLooper).idle()
            f.delete()
        }
    }
}
