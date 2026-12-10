package com.motionsalt.upscaler.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.motionsalt.colabhost.ColabAccount
import com.motionsalt.core.ColabCardAndStatusDetector
import com.motionsalt.core.Protocol
import com.motionsalt.upscaler.MsuApp
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.colab.ColabHostManager
import com.motionsalt.upscaler.colab.ColabHostMode
import com.motionsalt.upscaler.colab.ColabHostState
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.ui.theme.MsTheme
import com.motionsalt.upscaler.ui.theme.ThemeChoice
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.Base64
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = MsuApp::class)
class ConnectScreenF3Test {
    @get:Rule val compose = createComposeRule()
    private lateinit var app: MsuApp

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        ColabHostManager.init(app)
        ColabHostManager.removeAllAccounts()
        SessionRepository.disconnect()
        SessionRepository.toConnect()
    }

    @After
    fun tearDown() {
        ColabHostManager.stopColabSession()
        ColabHostManager.removeAllAccounts()
        SessionRepository.allowInsecure = false
        SessionRepository.disconnect()
        SessionRepository.toConnect()
    }

    @Test
    fun noAccountStateLeadsWithColabHostAndKeepsChromeSecondaryFallback() {
        var openInApp = 0
        var manageAccounts = 0
        compose.setContent {
            MsTheme(ThemeChoice.Dark) {
                ConnectScreen(
                    state = SessionState(),
                    savedHint = null,
                    onConnect = {},
                    onReconnect = {},
                    onForget = {},
                    onClearIssue = {},
                    colabHostState = ColabHostState(accounts = emptyList()),
                    onOpenColabInApp = { openInApp++ },
                    onManageAccounts = { manageAccounts++ },
                )
            }
        }
        compose.onNodeWithText(app.getString(R.string.connect_no_account)).assertIsDisplayed()
        compose.onNodeWithTag("connect_add_account_btn").assertIsDisplayed().performClick()
        assertEquals(1, manageAccounts)
        compose.onNodeWithTag("open_colab_in_app_btn").assertIsDisplayed().performClick()
        assertEquals(1, openInApp)
        compose.onNodeWithTag("chrome_fallback_btn").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.go_to_colab)).assertIsDisplayed()
    }

    @Test
    fun accountChosenStateSelectsAccountAndLaunchesSelectedAccountDirectly() {
        val acc1 = ColabHostManager.addAccount("Main T4", openSignInImmediately = false)
        val acc2 = ColabHostManager.addAccount("Backup GPU", openSignInImmediately = false)
        var picked: ColabAccount? = null
        compose.setContent {
            MsTheme(ThemeChoice.Dark) {
                ConnectScreen(
                    state = SessionState(),
                    savedHint = null,
                    onConnect = {},
                    onReconnect = {},
                    onForget = {},
                    onClearIssue = {},
                    colabHostState = ColabHostState(
                        accounts = listOf(acc1, acc2),
                        selectedAccountId = acc1.id,
                    ),
                    onSelectAccount = { picked = it },
                )
            }
        }
        compose.onNodeWithTag("connect_account_chip_${acc2.id}").assertIsDisplayed().performClick()
        assertEquals(acc2.id, picked?.id)

        // End-to-end manager selection -> openColabSelectedOrPrompt opens Backup GPU directly
        ColabHostManager.selectAccount(acc2.id)
        ColabHostManager.openColabSelectedOrPrompt()
        assertEquals(acc2.id, ColabHostManager.state.value.activeAccount?.id)
        assertEquals(ColabHostMode.Colab, ColabHostManager.state.value.mode)
        assertTrue(ColabHostManager.state.value.isBrowserVisible)
    }

    @Test
    fun waitingForCodeStateShowsActiveSessionAndWaitingMessage() {
        val acc = ColabAccount("a1", "Main T4", "msu_profile_1", 10L, 10L)
        compose.setContent {
            MsTheme(ThemeChoice.Dark) {
                ConnectScreen(
                    state = SessionState(),
                    savedHint = null,
                    onConnect = {},
                    onReconnect = {},
                    onForget = {},
                    onClearIssue = {},
                    colabHostState = ColabHostState(
                        accounts = listOf(acc),
                        activeAccount = acc,
                        selectedAccountId = acc.id,
                        mode = ColabHostMode.Colab,
                        isBrowserVisible = false,
                        isSessionActive = true,
                        lastDetectedCode = null,
                    ),
                )
            }
        }
        compose.onNodeWithText(app.getString(R.string.colab_session_active_label, "Main T4")).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.connect_waiting_code)).assertIsDisplayed()
    }

    @Test
    fun codeDetectedAutoPairsAndRecordsLastDetectedCode() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { ex ->
            val path = ex.requestURI.path.removePrefix("/api/v1")
            val body = when (path) {
                "/health" -> """{"session_id":"f3auto","api_version":"1.0.0","min_app_version":"1.0.0","gpu":{"name":"Tesla T4","mem_total_mb":15360},"setup":{"state":"idle","percent":0},"watchdog":"idle"}"""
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
            val pairJson = """{"v":1,"url":"http://127.0.0.1:${server.address.port}","token":"tokf3","id":"f3auto"}"""
            val code = "MSU1." + Base64.getUrlEncoder().withoutPadding().encodeToString(pairJson.toByteArray())
            val html = """<section class="msu-card" data-state="connected"><a href="motionsalt-upscaler://connect?code=$code">Continue</a></section>"""
            ColabHostManager.handleSignalsForTest(ColabCardAndStatusDetector.detectSignalsFromHtml(html))
            val deadline = System.currentTimeMillis() + 10_000
            while (SessionRepository.state.value.phase != Phase.Connected && System.currentTimeMillis() < deadline) {
                shadowOf(app.mainLooper).idleFor(java.time.Duration.ofMillis(100))
                Thread.sleep(20)
            }
            assertEquals(Phase.Connected, SessionRepository.state.value.phase)
            assertFalse(ColabHostManager.state.value.isBrowserVisible)
            val recorded = ColabHostManager.state.value.lastDetectedCode
            assertTrue(recorded != null && recorded.startsWith("MSU1."))
            assertEquals(Protocol.parse(code), Protocol.parse(recorded!!))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun autoSwitchFailedCopyFallbackCopiesCodePrefillsFieldAndConnects() {
        val acc = ColabAccount("a1", "Main T4", "msu_profile_1", 10L, 10L)
        val sampleCode = "MSU1.eyJ2IjoxLCJ1cmwiOiJodHRwczovL2V4YW1wbGUudHJ5Y2xvdWRmbGFyZS5jb20iLCJ0b2tlbiI6InQxIiwiaWQiOiJzMSJ9"
        var connectedWith: String? = null
        compose.setContent {
            MsTheme(ThemeChoice.Dark) {
                ConnectScreen(
                    state = SessionState(),
                    savedHint = null,
                    onConnect = { connectedWith = it },
                    onReconnect = {},
                    onForget = {},
                    onClearIssue = {},
                    colabHostState = ColabHostState(
                        accounts = listOf(acc),
                        activeAccount = acc,
                        selectedAccountId = acc.id,
                        mode = ColabHostMode.Colab,
                        isBrowserVisible = false,
                        isSessionActive = true,
                        lastDetectedCode = sampleCode,
                    ),
                )
            }
        }
        compose.onNodeWithText(app.getString(R.string.connect_code_ready_hint)).assertIsDisplayed()
        compose.onNodeWithTag("copy_connection_code_btn").performScrollTo().assertIsDisplayed().performClick()

        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
        assertEquals(sampleCode, clip)

        compose.onAllNodes(hasText(app.getString(R.string.connect)) and hasClickAction())
            .onFirst()
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        assertEquals(sampleCode, connectedWith)
    }

    @Test
    fun stringsContainNoKeepBrowserTabOpenInstructions() {
        val allStrings = listOf(
            app.getString(R.string.connect_hero_body),
            app.getString(R.string.step_open),
            app.getString(R.string.step_run),
            app.getString(R.string.step_tap),
            app.getString(R.string.onb2_body),
        ).joinToString(" ").lowercase()
        assertFalse(allStrings.contains("browser tab"))
        assertFalse(allStrings.contains("keep the tab"))
    }
}
