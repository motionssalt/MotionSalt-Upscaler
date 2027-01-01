package com.motionsalt.upscaler.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.motionsalt.upscaler.ui.components.*
import com.motionsalt.upscaler.ui.theme.MsTheme
import com.motionsalt.upscaler.ui.theme.ThemeChoice
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = android.app.Application::class)
class FoundationScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Test fun dark() = render(ThemeChoice.Dark)
    @Test fun light() = render(ThemeChoice.Light)
    @Test fun largeText() = render(ThemeChoice.Dark, 2f)

    private fun render(theme: ThemeChoice, fontScale: Float = 1f) {
        var taps = 0
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, fontScale)) {
            MsTheme(theme) {
                Surface(color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.fillMaxSize().testTag("foundation").verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        HeroCard {
                            BrandMark(48)
                            SectionHeader("SYSTEM", trailing = "v2")
                            CardTitle("Studio components")
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                StatusPill("Ready", Tone.Success, live = true)
                                StatusPill("GPU", Tone.Info)
                                StatusPill("Warn", Tone.Warning)
                            }
                            MsRingProgress(.62f) {
                                AnimatedNumber(62f, style = MaterialTheme.typography.titleLarge, formatter = { "${it.toInt()}%" })
                            }
                            MsProgress(.62f, paused = true)
                            MsButton("Render frame", { taps++ }, Modifier.fillMaxWidth())
                            MsButton("Retry", { taps++ }, Modifier.fillMaxWidth(), loading = true, loadingText = "Rendering preview")
                        }
                        StepperRow("Download weights", "running", "Getting model files", 62)
                        StatTile(MsIcons.Bolt, "62%", "GPU load")
                        SkeletonCard()
                        InfoRow("Waiting for a session", tone = Tone.Warning)
                        StateBlock(MsIcons.Timer, "No jobs yet", "Your finished videos will appear here.", illustration = IllustrationKind.FilmStrip)
                        AppTopBar("Navigation example", onBack = {})
                        MsCard {
                            MsLoading()
                            MsButton("Tonal", {}, style = BtnStyle.Tonal)
                            MsButton("Outlined", {}, style = BtnStyle.Outlined)
                            MsButton("Text action", {}, style = BtnStyle.Text)
                            MsButton("Danger action", {}, danger = true)
                            FieldCard("", {}, "Connection code", error = "Enter a code")
                            CodeChip("MSU1.example", {})
                            NumberedStep(1, "Run the notebook")
                            MsSegmented(listOf("Dark", "Light", "System"), "Dark", {})
                        }
                        SettingGroup("Advanced controls", initiallyOpen = true) {
                            Text("Advanced control example")
                        }
                    }
                }
            }
        }
            }
        compose.onNodeWithText("Render frame").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle { check(taps == 1) }
        compose.onNodeWithText("Rendering preview").performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag("foundation").performTouchInput { swipeDown() }
        val folder = File("build/outputs/ui-screens").apply { mkdirs() }
        val screenshot = File(folder, "foundation-${theme.name.lowercase()}-font-${fontScale}.png")
        compose.onRoot().captureRoboImage(screenshot)
        check(screenshot.length() > 1000) { "Screenshot missing or empty" }
        compose.onNodeWithText("Advanced control example").performScrollTo().assertIsDisplayed()
        val controls = File(folder, "foundation-controls-${theme.name.lowercase()}-font-${fontScale}.png")
        compose.onRoot().captureRoboImage(controls)
        check(controls.length() > 1000) { "Controls screenshot missing or empty" }
    }
}
