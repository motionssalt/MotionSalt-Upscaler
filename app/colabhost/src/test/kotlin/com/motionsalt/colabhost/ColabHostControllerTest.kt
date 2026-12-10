package com.motionsalt.colabhost

import android.content.Context
import android.view.View
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ColabHostControllerTest {
    private class RecordingProfileBackend(
        private val multiSupported: Boolean = true,
    ) : ProfileBackend {
        val profiles = linkedMapOf<String, MutableMap<String, String>>()
        val applied = mutableListOf<Pair<Int, String>>()
        val deleted = mutableListOf<String>()
        var fallbackClears = 0

        override fun isMultiProfileSupported(): Boolean = multiSupported
        override fun ensureProfile(profileName: String): Boolean {
            profiles.getOrPut(profileName) { mutableMapOf() }
            return true
        }
        override fun applyProfile(webView: WebView, profileName: String): Boolean {
            ensureProfile(profileName)
            applied += System.identityHashCode(webView) to profileName
            return multiSupported
        }
        override fun deleteProfile(profileName: String): Boolean {
            profiles.remove(profileName)
            deleted += profileName
            return true
        }
        override fun clearFallbackStorage() {
            fallbackClears++
        }
    }

    @Test
    fun profileIsolationAndKeepAliveLocksLifecycle() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val backend = RecordingProfileBackend(multiSupported = true)
        val engine = ColabProfileEngine(backend)
        val store = ColabAccountStore(
            ctx.getSharedPreferences("test_accounts", Context.MODE_PRIVATE),
            engine,
        )
        val a1 = store.addAccount("Alpha")
        val a2 = store.addAccount("Beta")

        val keepAliveTransitions = mutableListOf<Boolean>()
        val controller = ColabHostController(
            ctx,
            profileEngine = engine,
            callbacks = ColabHostController.Callbacks(
                onKeepAliveChanged = { keepAliveTransitions += it },
            ),
        )

        controller.openColab(a1)
        assertNotNull(controller.webView)
        assertTrue(controller.snapshot.value.keepAliveActive)
        assertTrue(controller.isWakeLockHeld)
        assertTrue(controller.isWifiLockHeld)
        assertEquals(a1.profileName, backend.applied.last().second)

        // Switching accounts builds a new WebView bound to account 2's isolated profile
        val firstHash = System.identityHashCode(controller.webView)
        controller.openColab(a2)
        val secondHash = System.identityHashCode(controller.webView)
        assertTrue(firstHash != secondHash)
        assertEquals(a2.profileName, backend.applied.last().second)

        // Clearing active account's profile stops session and releases locks
        assertTrue(controller.clearProfile(a2))
        assertNull(controller.webView)
        assertFalse(controller.snapshot.value.keepAliveActive)
        assertFalse(controller.isWakeLockHeld)
        assertFalse(controller.isWifiLockHeld)
        assertTrue(a2.profileName in backend.deleted)
        assertTrue(a1.profileName in backend.profiles)
        assertTrue(keepAliveTransitions.last() == false)
    }

    @Test
    fun allowListExternalAndPairingInterception() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val backend = RecordingProfileBackend()
        val blocked = mutableListOf<BlockedNavEvent>()
        val external = mutableListOf<Pair<String, String>>()
        val pairings = mutableListOf<String>()

        val controller = ColabHostController(
            ctx,
            profileEngine = ColabProfileEngine(backend),
            callbacks = ColabHostController.Callbacks(
                onPairingDetected = { pairings += it },
                onExternalLink = { u, h -> external += u to h },
                onBlockedNavigation = { blocked += it },
            ),
        )

        // Allowed hosts are NOT overridden
        assertFalse(controller.evaluateNavigationForTest("https://colab.research.google.com/", isMainFrame = true, hasUserGesture = false))
        assertFalse(controller.evaluateNavigationForTest("https://accounts.google.com/ServiceLogin", isMainFrame = true, hasUserGesture = true))

        // Pairing link intercepted
        assertTrue(controller.evaluateNavigationForTest("motionsalt-upscaler://connect?code=MSU1.abc", isMainFrame = false, hasUserGesture = true))
        assertEquals(listOf("motionsalt-upscaler://connect?code=MSU1.abc"), pairings)

        // Non-gesture external link is blocked
        assertTrue(controller.evaluateNavigationForTest("https://example.org/promo", isMainFrame = true, hasUserGesture = false))
        assertEquals("example.org", blocked.last().host)
        assertTrue(external.isEmpty())

        // User-tapped main-frame external link is routed to external handler
        assertTrue(controller.evaluateNavigationForTest("https://example.org/docs", isMainFrame = true, hasUserGesture = true))
        assertEquals("example.org", external.last().second)
    }

    @Test
    fun restrictedWebViewPreservesGenuineSettingsAndVisibilityGuard() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val wv = ColabHostWebView(ctx)
        assertTrue(wv.settings.javaScriptEnabled)
        assertTrue(wv.settings.domStorageEnabled)
        assertFalse(wv.settings.allowFileAccess)
        assertFalse(wv.settings.allowContentAccess)

        // When keepAliveActive is true, visibility guard keeps WebView visible without crashing
        wv.keepAliveActive = true
        wv.dispatchWindowVisibilityForTest(View.GONE)
        assertEquals(View.VISIBLE, wv.lastEffectiveWindowVisibility)
        wv.keepAliveActive = false
        wv.dispatchWindowVisibilityForTest(View.GONE)
        assertEquals(View.GONE, wv.lastEffectiveWindowVisibility)
        wv.destroy()
    }
}
