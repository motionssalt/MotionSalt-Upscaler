package com.motionsalt.upscaler

import android.Manifest
import android.os.Build
import android.util.Base64
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.motionsalt.upscaler.colab.ColabHostManager
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionRepository
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ColabAutoConnectAndroidTest {
    @get:Rule
    val grantNotifications: GrantPermissionRule = if (Build.VERSION.SDK_INT >= 33) {
        GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS)
    } else {
        GrantPermissionRule.grant()
    }

    private lateinit var server: FakeColabTestServer
    private lateinit var app: MsuApp
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as MsuApp
        ColabHostManager.init(app)
        SessionRepository.prefs.onboarded = true
        SessionRepository.prefs.colabPrivacyAccepted = true
        SessionRepository.allowInsecure = true
        server = FakeColabTestServer().also { it.start() }
        val pairJson = """{"v":1,"url":"${server.baseOrigin}","token":"emu_tok","id":"emu1"}"""
        val code = "MSU1." + Base64.encodeToString(pairJson.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        server.pairingCodeToServe = code
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            ColabHostManager.configureForTest(app, setOf(server.baseOrigin), "${server.baseOrigin}/colab?card=1")
            ColabHostManager.removeAllAccounts()
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun tearDown() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            ColabHostManager.stopColabSession()
            ColabHostManager.removeAllAccounts()
            ColabHostManager.resetTestOverrides()
        }
        SessionRepository.disconnect()
        SessionRepository.toConnect()
        SessionRepository.allowInsecure = false
        scenario?.close()
        server.stop()
    }

    @Test
    fun fakeColabCardAutoConnectsMinimizesAndEnforcesAllowList() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        assertNotNull(device.wait(Until.findObject(By.text(app.getString(R.string.colab_open_in_app))), 10_000))
        assertNotNull(device.findObject(By.text(app.getString(R.string.go_to_colab))))

        var acct: com.motionsalt.colabhost.ColabAccount? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            acct = ColabHostManager.addAccount("Emulator T4", openSignInImmediately = false)
            ColabHostManager.openColab(acct!!)
        }

        val deadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < deadline) {
            if (SessionRepository.state.value.phase == Phase.Connected && !ColabHostManager.state.value.isBrowserVisible) {
                break
            }
            Thread.sleep(150)
        }

        assertEquals(Phase.Connected, SessionRepository.state.value.phase)
        assertFalse(ColabHostManager.state.value.isBrowserVisible)
        assertTrue(ColabHostManager.state.value.isSessionActive)
        assertEquals("emu1", ColabHostManager.state.value.autoPairedSessionId)

        val indicator = app.getString(R.string.colab_session_active_label, "Emulator T4")
        assertNotNull("Expected indicator '$indicator' on screen", device.wait(Until.findObject(By.text(indicator)), 8_000))

        val blocked = ColabHostManager.evaluateNavigationForTest("https://evil.example.com/phish", isMainFrame = true, hasUserGesture = false)
        assertTrue(blocked)
        assertEquals("evil.example.com", ColabHostManager.state.value.pendingNavChoice?.host)

        val allowed = ColabHostManager.evaluateNavigationForTest("https://colab.research.google.com/drive/123", isMainFrame = true, hasUserGesture = true)
        assertFalse(allowed)
    }
}
