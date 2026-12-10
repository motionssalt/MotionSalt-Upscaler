package com.motionsalt.upscaler

import android.os.Handler
import android.os.Looper
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.util.Log
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.motionsalt.upscaler.colab.ColabHostManager
import com.motionsalt.upscaler.data.SessionRepository
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ColabProfileIsolationAndroidTest {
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
        runOnMainSync {
            ColabHostManager.configureForTest(app, setOf(server.baseOrigin), "${server.baseOrigin}/colab")
            ColabHostManager.removeAllAccounts()
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun tearDown() {
        runOnMainSync {
            ColabHostManager.stopColabSession()
            ColabHostManager.removeAllAccounts()
            ColabHostManager.resetTestOverrides()
        }
        scenario?.close()
        server.stop()
    }

    @Test
    fun multipleAccountsIsolateCookiesAndStorageAndWipeCleanly() {
        val wvPkg = runCatching { WebViewCompat.getCurrentWebViewPackage(app) }.getOrNull()
        Log.i("COLAB_KEEPALIVE_METRICS", "webviewPkg=${wvPkg?.packageName} version=${wvPkg?.versionName} multiProfile=${WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)}")
        assertTrue(
            "Expected MULTI_PROFILE support on emulator WebView",
            WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE),
        )
        val alpha = ColabHostManager.addAccount("Alpha", openSignInImmediately = false)
        val beta = ColabHostManager.addAccount("Beta", openSignInImmediately = false)

        runOnMainSync { ColabHostManager.openColab(alpha, "${server.baseOrigin}/profile-test?set=alpha") }
        val resAlphaWrite = awaitProfileResult("alpha")
        assertEquals("alpha", resAlphaWrite.getJSONObject("after").getString("cookie"))
        assertEquals("alpha", resAlphaWrite.getJSONObject("after").getString("ls"))

        runOnMainSync { ColabHostManager.openColab(beta, "${server.baseOrigin}/profile-test?set=beta") }
        val resBetaWrite = awaitProfileResult("beta")
        assertEquals("", resBetaWrite.getJSONObject("before").getString("cookie"))
        assertEquals("", resBetaWrite.getJSONObject("before").getString("ls"))
        assertEquals("beta", resBetaWrite.getJSONObject("after").getString("cookie"))
        assertEquals("beta", resBetaWrite.getJSONObject("after").getString("ls"))

        runOnMainSync { ColabHostManager.openColab(alpha, "${server.baseOrigin}/profile-test") }
        val resAlphaRead = awaitProfileResult("alpha")
        assertEquals("alpha", resAlphaRead.getJSONObject("after").getString("cookie"))
        assertEquals("alpha", resAlphaRead.getJSONObject("after").getString("ls"))

        runOnMainSync { ColabHostManager.removeAccount(alpha.id) }
        awaitProfileAbsent(alpha.profileName)
        val remainingProfiles = runOnMainSyncResult { ProfileStore.getInstance().getAllProfileNames() }
        assertFalse("Expected ${alpha.profileName} to be deleted, remaining=$remainingProfiles", remainingProfiles.contains(alpha.profileName))
        assertTrue(remainingProfiles.contains(beta.profileName))

        runOnMainSync { ColabHostManager.openColab(beta, "${server.baseOrigin}/profile-test") }
        val resBetaAfterAlphaDelete = awaitProfileResult("beta")
        assertEquals("beta", resBetaAfterAlphaDelete.getJSONObject("after").getString("cookie"))
        assertEquals("beta", resBetaAfterAlphaDelete.getJSONObject("after").getString("ls"))

        runOnMainSync { ColabHostManager.removeAllAccounts() }
        awaitProfileAbsent(beta.profileName)
        val afterAllProfiles = runOnMainSyncResult { ProfileStore.getInstance().getAllProfileNames() }
        assertFalse(afterAllProfiles.contains(beta.profileName))
    }

    private fun awaitProfileAbsent(profileName: String) {
        val deadline = System.currentTimeMillis() + 6_000
        while (System.currentTimeMillis() < deadline) {
            val names = runOnMainSyncResult { ProfileStore.getInstance().getAllProfileNames() }
            if (!names.contains(profileName)) return
            Thread.sleep(100)
        }
    }

    private fun awaitProfileResult(expectedAfterCookie: String): JSONObject {
        val deadline = System.currentTimeMillis() + 15_000
        while (System.currentTimeMillis() < deadline) {
            val raw = evalJs("window.__profileResult || ''")
            if (raw.isNotBlank()) {
                val obj = runCatching { JSONObject(raw) }.getOrNull()
                if (obj != null && obj.optJSONObject("after")?.optString("cookie") == expectedAfterCookie) {
                    return obj
                }
            }
            Thread.sleep(150)
        }
        fail("Timed out waiting for profile-test page with expected cookie=$expectedAfterCookie")
        throw AssertionError()
    }

    private fun evalJs(script: String): String {
        val latch = CountDownLatch(1)
        var out = ""
        Handler(Looper.getMainLooper()).post {
            val wv = ColabHostManager.webView
            if (wv == null) {
                latch.countDown()
                return@post
            }
            wv.evaluateJavascript(script) { value ->
                out = runCatching { JSONTokener(value).nextValue() as? String }.getOrNull().orEmpty()
                latch.countDown()
            }
        }
        latch.await(5, TimeUnit.SECONDS)
        return out
    }

    private fun runOnMainSync(block: () -> Unit) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
    }

    private fun <T> runOnMainSyncResult(block: () -> T): T {
        var res: T? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { res = block() }
        @Suppress("UNCHECKED_CAST")
        return res as T
    }
}
