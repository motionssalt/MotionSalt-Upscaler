package com.motionsalt.upscaler

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.motionsalt.core.AlertTarget
import com.motionsalt.core.ColabCardAndStatusDetector
import com.motionsalt.core.NotifChannel
import com.motionsalt.core.Protocol
import com.motionsalt.upscaler.colab.ColabHostManager
import com.motionsalt.upscaler.colab.ColabHostMode
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.ui.ColabHostBrowserOverlay
import com.motionsalt.upscaler.ui.ConnectScreen
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.util.Base64
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ColabHostManagerTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var app: MsuApp

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ColabHostManager.resetTestOverrides()
        ColabHostManager.removeAllAccounts()
        SessionRepository.prefs.notifyLedger = null
        app.getSystemService(NotificationManager::class.java).cancelAll()
    }

    @After
    fun tearDown() {
        ColabHostManager.stopColabSession()
        ColabHostManager.removeAllAccounts()
        SessionRepository.disconnect()
        SessionRepository.toConnect()
        SessionRepository.allowInsecure = false
        app.getSystemService(NotificationManager::class.java).cancelAll()
    }

    @Test
    fun backupRulesExcludeAccountsAndWebViewProfiles() {
        val manifest = File("src/main/AndroidManifest.xml").takeIf { it.exists() }
            ?: File("app/src/main/AndroidManifest.xml")
        val manifestText = manifest.readText()
        assertTrue(manifestText.contains("""android:allowBackup="false""""))
        assertTrue(manifestText.contains("""android:fullBackupContent="@xml/backup_rules""""))
        assertTrue(manifestText.contains("""android:dataExtractionRules="@xml/data_extraction_rules""""))

        val backupRules = File(manifest.parentFile, "res/xml/backup_rules.xml").readText()
        assertTrue(backupRules.contains("msu_colab_accounts.xml"))
        assertTrue(backupRules.contains("app_webview"))

        val extractionRules = File(manifest.parentFile, "res/xml/data_extraction_rules.xml").readText()
        assertTrue(extractionRules.contains("msu_colab_accounts.xml"))
    }

    @Test
    fun flagSecureAppliedOnlyWhileBrowserOverlayIsVisible() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            val acc = ColabHostManager.addAccount("Primary", openSignInImmediately = false)

            ColabHostManager.openColab(acc)
            compose.waitForIdle()
            shadowOf(app.mainLooper).idle()
            assertTrue(ColabHostManager.state.value.isBrowserVisible)
            assertTrue((activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0)

            ColabHostManager.minimizeBrowser()
            compose.waitForIdle()
            shadowOf(app.mainLooper).idle()
            assertFalse(ColabHostManager.state.value.isBrowserVisible)
            assertTrue(ColabHostManager.state.value.isSessionActive)
            assertTrue((activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) == 0)
        } finally {
            ColabHostManager.stopColabSession()
            controller.destroy()
        }
    }

    @Test
    fun connectScreenHasPrimaryInAppEntryAndChromeFallback() {
        var inAppClicked = false
        compose.setContent {
            ConnectScreen(
                state = SessionState(),
                savedHint = null,
                onConnect = {},
                onReconnect = {},
                onForget = {},
                onClearIssue = {},
                onOpenColabInApp = { inAppClicked = true },
            )
        }
        compose.onNodeWithText(app.getString(R.string.colab_open_in_app)).performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText(app.getString(R.string.go_to_colab)).performScrollTo().assertIsDisplayed()
        assertTrue(inAppClicked)
    }

    @Test
    fun autoConnectPairsFromCardAndMinimizesWhileKeepingSessionActive() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val path = ex.requestURI.path.removePrefix("/api/v1")
            val body = when (path) {
                "/health" -> """{"session_id":"auto1","api_version":"1.0.0","min_app_version":"1.0.0","gpu":{"name":"Tesla T4","mem_total_mb":15360},"setup":{"state":"idle","percent":0},"watchdog":"idle"}"""
                "/capabilities" -> """{"features":{"pause":false}}"""
                "/jobs" -> """{"jobs":[]}"""
                else -> "{}"
            }.toByteArray()
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            SessionRepository.allowInsecure = true
            val acc = ColabHostManager.addAccount("Main T4", openSignInImmediately = false)
            ColabHostManager.openColab(acc)
            assertTrue(ColabHostManager.state.value.isBrowserVisible)

            val pairJson = """{"v":1,"url":"http://127.0.0.1:${server.address.port}","token":"tok123","id":"auto1"}"""
            val code = "MSU1." + Base64.getUrlEncoder().withoutPadding().encodeToString(pairJson.toByteArray())
            val html = """<section class="msu-card" data-state="connected"><a href="motionsalt-upscaler://connect?code=$code">Continue</a></section>"""
            val signals = ColabCardAndStatusDetector.detectSignalsFromHtml(html)
            ColabHostManager.handleSignalsForTest(signals)

            val deadline = System.currentTimeMillis() + 10_000
            while (SessionRepository.state.value.phase != Phase.Connected && System.currentTimeMillis() < deadline) {
                shadowOf(app.mainLooper).idleFor(java.time.Duration.ofMillis(100))
                Thread.sleep(20)
            }

            assertEquals(Phase.Connected, SessionRepository.state.value.phase)
            assertFalse(ColabHostManager.state.value.isBrowserVisible)
            assertTrue(ColabHostManager.state.value.isSessionActive)
            assertEquals("auto1", ColabHostManager.state.value.autoPairedSessionId)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun gpuLimitAndDisconnectFixturesTriggerHelperAndNotification() {
        val a1 = ColabHostManager.addAccount("Primary", openSignInImmediately = false)
        val a2 = ColabHostManager.addAccount("Backup GPU", openSignInImmediately = false)
        ColabHostManager.openColab(a1)

        val gpuHtml = """<md-dialog role="dialog"><h2>Cannot connect to GPU backend</h2><p>You cannot currently connect to a GPU due to usage limits in Colab.</p></md-dialog>"""
        ColabHostManager.handleSignalsForTest(ColabCardAndStatusDetector.detectSignalsFromHtml(gpuHtml))

        val discHtml = """<div role="dialog"><h2>Runtime disconnected</h2><p>Your session crashed for an unknown reason.</p></div>"""
        ColabHostManager.handleSignalsForTest(ColabCardAndStatusDetector.detectSignalsFromHtml(discHtml))

        val state = ColabHostManager.state.value
        assertNotNull(state.gpuUnavailableReason)
        assertNotNull(state.runtimeDisconnectedReason)

        // Verify disconnect alert notification posted on session_events channel with Open Colab target
        val nm = app.getSystemService(NotificationManager::class.java)
        val notif = nm.activeNotifications.firstOrNull { it.id == SessionService.ID_COLAB_DISCONNECT_ALERT }?.notification
        assertNotNull(notif)
        assertEquals(NotifChannel.Alert.id, notif!!.channelId)
        assertEquals(AlertTarget.ColabHost.encode(), shadowOf(notif.contentIntent).savedIntent.getStringExtra(SessionService.EXTRA_ALERT_TARGET))
        assertTrue(notif.actions?.any { it.title.toString() == app.getString(R.string.open_colab) } == true)

        // Verify UI shows GPU helper with one-tap button for Backup GPU and disconnect banner
        compose.setContent {
            ColabHostBrowserOverlay(ColabHostManager.state.value)
        }
        compose.onNodeWithTag("colab_gpu_helper").assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.colab_gpu_unavailable_msg)).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.colab_try_account, a2.nickname)).assertIsDisplayed().performClick()
        assertEquals(a2.id, ColabHostManager.state.value.activeAccount?.id)
        assertNull(ColabHostManager.state.value.gpuUnavailableReason)
    }

    @Test
    fun accountStoreWipeRemovesActiveSessionAndAllAccounts() {
        val a1 = ColabHostManager.addAccount("Alpha", openSignInImmediately = false)
        ColabHostManager.addAccount("Beta", openSignInImmediately = false)
        ColabHostManager.openColab(a1)
        assertTrue(ColabHostManager.state.value.isSessionActive)

        ColabHostManager.removeAllAccounts()
        assertTrue(ColabHostManager.state.value.accounts.isEmpty())
        assertFalse(ColabHostManager.state.value.isSessionActive)
        assertFalse(ColabHostManager.isWakeLockHeld)
        assertFalse(ColabHostManager.isWifiLockHeld)
    }

    @Test
    fun googleSignInMultiStepCountryFlowAutoCompletesAndSavesAccount() {
        val draft = ColabHostManager.addAccount("Poland VPN", openSignInImmediately = true)
        assertTrue(ColabHostManager.state.value.isBrowserVisible)
        assertEquals(ColabHostMode.SignIn, ColabHostManager.state.value.mode)
        assertTrue(ColabHostManager.state.value.accounts.none { it.id == draft.id })

        // Country redirect + home address interstitial must not be blocked and must not close sign-in
        assertFalse(ColabHostManager.evaluateNavigationForTest("https://accounts.google.pl/ServiceLogin", isMainFrame = true, hasUserGesture = false))
        assertFalse(ColabHostManager.evaluateNavigationForTest("https://gds.google.pl/web/homeaddress", isMainFrame = true, hasUserGesture = true))
        ColabHostManager.processUrlChangeForTest("https://gds.google.pl/web/homeaddress")
        assertTrue(ColabHostManager.state.value.isBrowserVisible)
        assertNull(ColabHostManager.state.value.pendingNavChoice)

        // Landing on Google Account home closes sign-in and persists + selects account
        ColabHostManager.processUrlChangeForTest("https://myaccount.google.pl/?pli=1")
        val state = ColabHostManager.state.value
        assertFalse(state.isBrowserVisible)
        assertEquals(ColabHostMode.Idle, state.mode)
        assertTrue(state.accounts.any { it.id == draft.id && it.nickname == "Poland VPN" })
        assertEquals(draft.id, state.selectedAccountId)
    }

    @Test
    fun manualDoneFallbackSavesAccountAndUnknownHostOffersChoiceUi() {
        val draft = ColabHostManager.addAccount("Manual Fallback", openSignInImmediately = true)
        // Unknown host offers Allow once / Open in browser UI instead of dead-end block
        assertTrue(ColabHostManager.evaluateNavigationForTest("https://external-check.example.org/verify", isMainFrame = true, hasUserGesture = false))
        assertNotNull(ColabHostManager.state.value.pendingNavChoice)

        compose.setContent {
            ColabHostBrowserOverlay(ColabHostManager.state.value)
        }
        compose.onNodeWithTag("colab_unknown_host_choice").assertIsDisplayed()
        compose.onNodeWithTag("colab_allow_once_btn").assertIsDisplayed()
        compose.onNodeWithTag("colab_open_browser_btn").assertIsDisplayed()
        compose.onNodeWithTag("colab_signin_done_btn").assertIsDisplayed().performClick()

        val state = ColabHostManager.state.value
        assertFalse(state.isBrowserVisible)
        assertTrue(state.accounts.any { it.id == draft.id })
    }
}
