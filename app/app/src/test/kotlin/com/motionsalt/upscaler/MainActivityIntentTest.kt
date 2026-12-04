package com.motionsalt.upscaler

import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionRepository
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
}
