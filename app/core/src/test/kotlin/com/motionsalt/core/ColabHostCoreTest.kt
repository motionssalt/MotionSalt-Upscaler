package com.motionsalt.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ColabHostCoreTest {
    private fun fixture(name: String): String {
        val stream = javaClass.classLoader!!.getResourceAsStream("colab_fixtures/$name")
            ?: error("Missing fixture $name")
        return stream.bufferedReader().readText()
    }

    @Test
    fun allowListAllowsColabAndGoogleSignIn() {
        val allowList = ColabHostAllowList()
        assertEquals(NavDecision.Allow, allowList.evaluate("https://colab.research.google.com/github/motionssalt/MotionSalt-Upscaler/blob/main/notebooks/MotionSalt_Upscaler_App.ipynb", isMainFrame = true, hasUserGesture = true))
        assertEquals(NavDecision.Allow, allowList.evaluate("https://accounts.google.com/v3/signin/identifier", isMainFrame = true, hasUserGesture = false))
        assertEquals(NavDecision.Allow, allowList.evaluate("https://12345-colab.googleusercontent.com/outputframe.html", isMainFrame = false, hasUserGesture = false))
        assertEquals(NavDecision.Allow, allowList.evaluate("https://ssl.gstatic.com/colab/app.js", isMainFrame = false, hasUserGesture = false))
        assertEquals(NavDecision.Allow, allowList.evaluate("https://colab-pa.clients6.google.com/\$rpc", isMainFrame = false, hasUserGesture = false))
    }

    @Test
    fun allowListBlocksArbitraryHostsAndNonHttps() {
        val allowList = ColabHostAllowList()
        val blocked = allowList.evaluate("https://evil.example.com/phish", isMainFrame = false, hasUserGesture = false)
        assertTrue(blocked is NavDecision.Block)
        assertEquals("evil.example.com", (blocked as NavDecision.Block).host)

        val blockedGoogleRoot = allowList.evaluate("https://www.google.com/search?q=cats", isMainFrame = false, hasUserGesture = false)
        assertTrue(blockedGoogleRoot is NavDecision.Block)

        val blockedFile = allowList.evaluate("file:///sdcard/secret.txt", isMainFrame = true, hasUserGesture = true)
        assertTrue(blockedFile is NavDecision.Block)

        val blockedHttp = allowList.evaluate("http://colab.research.google.com/", isMainFrame = true, hasUserGesture = true)
        assertTrue(blockedHttp is NavDecision.Block)
    }

    @Test
    fun allowListOpensExternalOnlyOnMainFrameUserTap() {
        val allowList = ColabHostAllowList()
        val noGesture = allowList.evaluate("https://github.com/motionssalt/MotionSalt-Upscaler", isMainFrame = true, hasUserGesture = false)
        assertTrue(noGesture is NavDecision.Block)

        val subFrameTap = allowList.evaluate("https://github.com/motionssalt/MotionSalt-Upscaler", isMainFrame = false, hasUserGesture = true)
        assertTrue(subFrameTap is NavDecision.Block)

        val userTap = allowList.evaluate("https://github.com/motionssalt/MotionSalt-Upscaler", isMainFrame = true, hasUserGesture = true)
        assertTrue(userTap is NavDecision.OpenExternal)
        assertEquals("github.com", (userTap as NavDecision.OpenExternal).host)
    }

    @Test
    fun allowListInterceptsPairingLinksAndTestOrigin() {
        val allowList = ColabHostAllowList(extraAllowedOrigins = setOf("http://127.0.0.1:8080"))
        val deepLink = allowList.evaluate("motionsalt-upscaler://connect?code=MSU1.abc", isMainFrame = false, hasUserGesture = true)
        assertTrue(deepLink is NavDecision.InterceptPairing)

        val intentLink = allowList.evaluate("intent://connect?code=MSU1.abc#Intent;scheme=motionsalt-upscaler;end", isMainFrame = true, hasUserGesture = true)
        assertTrue(intentLink is NavDecision.InterceptPairing)

        assertEquals(NavDecision.Allow, allowList.evaluate("http://127.0.0.1:8080/colab", isMainFrame = true, hasUserGesture = false))
        assertTrue(allowList.evaluate("http://127.0.0.1:9090/other", isMainFrame = true, hasUserGesture = false) is NavDecision.Block)
    }

    @Test
    fun observerAllowedOriginsRestrictToColabAndOutputFrames() {
        val allowList = ColabHostAllowList()
        assertTrue(allowList.isObserverAllowedOrigin("https://colab.research.google.com"))
        assertTrue(allowList.isObserverAllowedOrigin("https://xyz-colab.googleusercontent.com"))
        assertTrue(!allowList.isObserverAllowedOrigin("https://accounts.google.com"))
        assertTrue(!allowList.isObserverAllowedOrigin("https://myaccount.google.com"))
    }

    @Test
    fun detectorParsesConnectedFixtureAndHandlesBrokenHtmlDefensively() {
        val html = fixture("pairing_card_connected.html")
        val pairing = ColabCardAndStatusDetector.extractFromHtml(html)
        assertNotNull(pairing)
        assertEquals("fixture-session-1", pairing!!.id)
        assertEquals("https://fake-tunnel.trycloudflare.com", pairing.url)
        assertEquals("fixture_token_1234567890", pairing.token)

        assertNull(ColabCardAndStatusDetector.extractFromHtml("<div>MSU1.not_valid_base64!!</div>"))
        assertNull(ColabCardAndStatusDetector.extractFromHtml(""))
    }

    @Test
    fun detectorRecognizesStoppedCardAndColabVerdictFixtures() {
        val stopped = ColabCardAndStatusDetector.detectSignalsFromHtml(fixture("pairing_card_stopped.html"))
        assertTrue(stopped.any { it is ColabPageSignal.CardStopped })

        val gpuLimit = ColabCardAndStatusDetector.detectSignalsFromHtml(fixture("colab_gpu_limit_dialog.html"))
        assertTrue(gpuLimit.any { it is ColabPageSignal.GpuUnavailable })

        val noGpu = ColabCardAndStatusDetector.detectSignalsFromHtml(fixture("colab_no_gpu_available.html"))
        assertTrue(noGpu.any { it is ColabPageSignal.GpuUnavailable })

        val disconnected = ColabCardAndStatusDetector.detectSignalsFromHtml(fixture("colab_runtime_disconnected.html"))
        assertTrue(disconnected.any { it is ColabPageSignal.RuntimeDisconnected })

        val normal = ColabCardAndStatusDetector.detectSignalsFromHtml(fixture("colab_normal_connected.html"))
        assertTrue(normal.isEmpty())
    }

    @Test
    fun detectorParsesObserverJsonMessagesSafely() {
        val code = Protocol.encode(Pairing("https://fake.trycloudflare.com", "tok_123456", "sess_9"))
        val pairingSignals = ColabCardAndStatusDetector.parseObserverMessage("""{"type":"pairing","code":"$code"}""")
        assertEquals(1, pairingSignals.size)
        assertEquals("sess_9", (pairingSignals.first() as ColabPageSignal.PairingDetected).pairing.id)

        val statusSignals = ColabCardAndStatusDetector.parseObserverMessage("""{"type":"status","text":"Session toolbar","reconnectVisible":true}""")
        assertTrue(statusSignals.any { it is ColabPageSignal.RuntimeDisconnected })

        assertTrue(ColabCardAndStatusDetector.parseObserverMessage("not json").isEmpty())
    }
}
