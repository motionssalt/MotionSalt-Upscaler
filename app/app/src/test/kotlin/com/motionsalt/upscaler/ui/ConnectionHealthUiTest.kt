package com.motionsalt.upscaler.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.motionsalt.core.LinkState
import com.motionsalt.upscaler.ui.components.AppTopBar
import com.motionsalt.upscaler.ui.components.ConnectionHealthUi
import com.motionsalt.upscaler.ui.components.LocalConnectionHealth
import com.motionsalt.upscaler.ui.theme.MsTheme
import com.motionsalt.upscaler.ui.theme.ThemeChoice
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = android.app.Application::class)
class ConnectionHealthUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun liveStateShowsBadgeAndOpensPanelWithoutReconnect() {
        val health = ConnectionHealthUi(
            state = LinkState.Live,
            sinceUpdateS = 1,
            rttMs = 142,
            provider = "Cloudflare",
            uptimeS = 3725,
        )
        compose.setContent {
            MsTheme(ThemeChoice.Dark) {
                Surface(Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalConnectionHealth provides health) {
                        Column { AppTopBar("Jobs") }
                    }
                }
            }
        }
        compose.onNodeWithTag("conn_health_badge").assertIsDisplayed()
        compose.onNodeWithText("Live").assertIsDisplayed()
        compose.onNodeWithContentDescription("Connection health: Live. Tap for details.").assertExists()

        compose.onNodeWithTag("conn_health_badge").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("conn_health_sheet").assertIsDisplayed()
        compose.onNodeWithText("Just now").assertIsDisplayed()
        compose.onNodeWithText("142 ms").assertIsDisplayed()
        compose.onNodeWithText("Cloudflare").assertIsDisplayed()
        compose.onNodeWithText("1h 2m").assertIsDisplayed()
        compose.onNodeWithTag("conn_health_reconnect").assertDoesNotExist()
    }

    @Test fun slowStateShowsSlowLabelAndSecondsAgo() {
        val health = ConnectionHealthUi(
            state = LinkState.Slow,
            sinceUpdateS = 14,
            rttMs = 4900,
            provider = "Pinggy",
            uptimeS = 95,
        )
        compose.setContent {
            MsTheme(ThemeChoice.Light) {
                Surface(Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalConnectionHealth provides health) {
                        Column { AppTopBar("Settings") }
                    }
                }
            }
        }
        compose.onNodeWithText("Slow").assertIsDisplayed()
        compose.onNodeWithTag("conn_health_badge").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("14 s ago").assertIsDisplayed()
        compose.onNodeWithText("4900 ms").assertIsDisplayed()
        compose.onNodeWithText("Pinggy").assertIsDisplayed()
        compose.onNodeWithText("1m 35s").assertIsDisplayed()
        compose.onNodeWithTag("conn_health_reconnect").assertDoesNotExist()
    }

    @Test fun noSignalStateShowsReconnectActionInPanel() {
        var reconnected = false
        val health = ConnectionHealthUi(
            state = LinkState.NoSignal,
            sinceUpdateS = 32,
            rttMs = null,
            provider = "localhost.run",
            uptimeS = 600,
            onReconnect = { reconnected = true },
        )
        compose.setContent {
            MsTheme(ThemeChoice.Dark) {
                Surface(Modifier.fillMaxSize()) {
                    CompositionLocalProvider(LocalConnectionHealth provides health) {
                        Column { AppTopBar("Logs") }
                    }
                }
            }
        }
        compose.onNodeWithText("No signal").assertIsDisplayed()
        compose.onNodeWithTag("conn_health_badge").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("32 s ago").assertIsDisplayed()
        compose.onNodeWithText("Unavailable").assertIsDisplayed()
        compose.onNodeWithText("localhost.run").assertIsDisplayed()
        compose.onNodeWithTag("conn_health_reconnect").assertIsDisplayed().performClick()
        assertTrue(reconnected)
    }
}
