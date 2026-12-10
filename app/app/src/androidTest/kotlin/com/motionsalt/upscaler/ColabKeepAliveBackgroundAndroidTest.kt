package com.motionsalt.upscaler

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import androidx.test.uiautomator.UiDevice
import androidx.webkit.WebViewCompat
import com.motionsalt.upscaler.colab.ColabHostManager
import com.motionsalt.upscaler.data.SessionRepository
import java.io.File
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ColabKeepAliveBackgroundAndroidTest {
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
        server = FakeColabTestServer().also { it.start() }
        SessionRepository.disconnect()
        SessionRepository.toConnect()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            ColabHostManager.configureForTest(app, setOf(server.baseOrigin), "${server.baseOrigin}/colab")
            ColabHostManager.removeAllAccounts()
        }
        val nm = app.getSystemService(NotificationManager::class.java)
        val clearDeadline = System.currentTimeMillis() + 3_000
        while (System.currentTimeMillis() < clearDeadline && nm.activeNotifications.any { it.id == SessionService.ID }) {
            Thread.sleep(100)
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
        scenario?.close()
        server.stop()
    }

    @Test
    fun hiddenWebViewContinuesOneSecondPingsThroughHomeAndScreenOffForFiveMinutes() {
        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val power = app.getSystemService(PowerManager::class.java)
        val nm = app.getSystemService(NotificationManager::class.java)

        var acct: com.motionsalt.colabhost.ColabAccount? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            acct = ColabHostManager.addAccount("KeepAlive GPU", openSignInImmediately = false)
            ColabHostManager.openColab(acct!!)
        }

        val wsDeadline = System.currentTimeMillis() + 20_000
        while (System.currentTimeMillis() < wsDeadline && server.pingsSnapshot().size < 6) {
            Thread.sleep(250)
        }
        assertTrue("Expected >= 6 initial foreground pings, got ${server.pingsSnapshot().size}", server.pingsSnapshot().size >= 6)
        assertTrue(ColabHostManager.isWakeLockHeld)
        assertTrue(ColabHostManager.isWifiLockHeld)

        val fgWaitDeadline = System.currentTimeMillis() + 10_000
        var fgNotif: Notification? = null
        while (System.currentTimeMillis() < fgWaitDeadline) {
            val candidate = nm.activeNotifications.firstOrNull { it.id == SessionService.ID }?.notification
            if (candidate?.extras?.getString(Notification.EXTRA_TITLE) == "Colab session active (KeepAlive GPU)") {
                fgNotif = candidate
                break
            }
            Thread.sleep(200)
        }
        val activeSummary = nm.activeNotifications.joinToString { "${it.id}:${it.notification.extras.getString(Notification.EXTRA_TITLE)}" }
        assertNotNull(
            "Expected active SessionService foreground notification (notifEnabled=${nm.areNotificationsEnabled()}, active=[$activeSummary])",
            fgNotif,
        )
        assertEquals("Colab session active (KeepAlive GPU)", fgNotif!!.extras.getString(Notification.EXTRA_TITLE))

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            ColabHostManager.minimizeBrowser()
        }
        assertFalse(ColabHostManager.state.value.isBrowserVisible)
        val minStartCount = server.pingsSnapshot().size
        Thread.sleep(10_000)
        val minEndCount = server.pingsSnapshot().size
        val minimizedPings = minEndCount - minStartCount
        assertTrue("Expected >= 7 pings during 10s minimized UI, got $minimizedPings", minimizedPings >= 7)

        device.pressHome()
        Thread.sleep(1_000)
        device.sleep()
        Thread.sleep(1_500)
        val screenWentOff = !power.isInteractive

        val bgStartMs = System.currentTimeMillis()
        val bgStartCount = server.pingsSnapshot().size
        val bgTargetDurationMs = 315_000L
        while (System.currentTimeMillis() - bgStartMs < bgTargetDurationMs) {
            Thread.sleep(1_000)
        }
        val bgEndMs = System.currentTimeMillis()
        val allAfterBg = server.pingsSnapshot()
        val bgPings = allAfterBg.drop(bgStartCount)
        val bgDurationSec = (bgEndMs - bgStartMs) / 1000.0

        device.wakeUp()
        Thread.sleep(500)
        runCatching { device.executeShellCommand("wm dismiss-keyguard") }
        val launchIntent = app.packageManager.getLaunchIntentForPackage(app.packageName)!!.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        app.startActivity(launchIntent)
        Thread.sleep(2_000)

        val resumeStartCount = server.pingsSnapshot().size
        Thread.sleep(10_000)
        val resumePings = server.pingsSnapshot().size - resumeStartCount

        assertTrue(
            "SessionService notification lost during background/screen-off",
            nm.activeNotifications.any { it.id == SessionService.ID },
        )

        val gaps = bgPings.zipWithNext { a, b -> b.arrivalElapsedMs - a.arrivalElapsedMs }.sorted()
        val minGapMs = gaps.firstOrNull() ?: -1L
        val medianGapMs = if (gaps.isEmpty()) -1L else gaps[gaps.size / 2]
        val p95GapMs = if (gaps.isEmpty()) -1L else gaps[((gaps.size - 1) * 0.95).toInt()]
        val maxGapMs = gaps.lastOrNull() ?: -1L

        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            ColabHostManager.stopColabSession()
        }
        Thread.sleep(2_000)
        val afterStopCount = server.pingsSnapshot().size
        Thread.sleep(4_000)
        val postStopDelta = server.pingsSnapshot().size - afterStopCount

        val wvPkg = runCatching { WebViewCompat.getCurrentWebViewPackage(app)?.versionName ?: "unknown" }.getOrDefault("unknown")
        val metrics = JSONObject().apply {
            put("android_sdk", Build.VERSION.SDK_INT)
            put("webview_version", wvPkg)
            put("screen_went_off", screenWentOff)
            put("foreground_pings", minStartCount)
            put("minimized_10s_pings", minimizedPings)
            put("background_screen_off_duration_s", bgDurationSec)
            put("background_screen_off_pings", bgPings.size)
            put("expected_approx_pings", bgDurationSec.toInt())
            put("gap_min_ms", minGapMs)
            put("gap_median_ms", medianGapMs)
            put("gap_p95_ms", p95GapMs)
            put("gap_max_ms", maxGapMs)
            put("after_resume_10s_pings", resumePings)
            put("post_stop_4s_pings", postStopDelta)
            put("wake_lock_held_after_stop", ColabHostManager.isWakeLockHeld)
            put("wifi_lock_held_after_stop", ColabHostManager.isWifiLockHeld)
            put("session_active_after_stop", ColabHostManager.state.value.isSessionActive)
        }
        Log.i("COLAB_KEEPALIVE_METRICS", metrics.toString())
        File(app.filesDir, "colab_keepalive_metrics.json").writeText(metrics.toString(2))
        app.getExternalFilesDir(null)?.let { File(it, "colab_keepalive_metrics.json").writeText(metrics.toString(2)) }

        assertTrue("Expected screen to go off after device.sleep()", screenWentOff)
        assertTrue(
            "Expected continuous ~1/s pings over ${bgDurationSec}s (at least 250 pings), got ${bgPings.size}",
            bgPings.size >= 250,
        )
        assertTrue("Expected max interval <= 5000 ms during background/screen-off, got ${maxGapMs} ms", maxGapMs in 1..5_000)
        assertTrue("Expected >= 7 pings in 10s after resume, got $resumePings", resumePings >= 7)
        assertEquals("Expected 0 pings after stopColabSession()", 0, postStopDelta)
        assertFalse(ColabHostManager.isWakeLockHeld)
        assertFalse(ColabHostManager.isWifiLockHeld)
        assertFalse(ColabHostManager.state.value.isSessionActive)
    }
}
