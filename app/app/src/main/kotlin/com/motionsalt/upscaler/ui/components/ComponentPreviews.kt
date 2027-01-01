package com.motionsalt.upscaler.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.motionsalt.upscaler.ui.theme.MsTheme
import com.motionsalt.upscaler.ui.theme.ThemeChoice

@Composable
private fun FoundationGallery() {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            HeroCard {
                BrandMark(48)
                SectionHeader("SESSION STATUS", trailing = "v2")
                CardTitle("Studio components")
                StatusPill("Ready", Tone.Success, live = true)
                MsRingProgress(0.68f) {
                    AnimatedNumber(68f, style = MaterialTheme.typography.titleLarge, formatter = { "${it.toInt()}%" })
                }
                MsProgress(0.68f)
                MsButton("Render frame", {}, Modifier.fillMaxWidth(), large = true)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile(MsIcons.Bolt, "14.2 fps", "Speed", Modifier.weight(1f))
                StatTile(MsIcons.Timer, "2m 18s", "ETA", Modifier.weight(1f))
            }
            StepperRow("Download weights", "running", "Getting model files", 62)
            SkeletonCard(lines = 2)
            StateBlock(MsIcons.Movie, "No jobs yet", "Your finished videos will appear here.", illustration = IllustrationKind.FilmStrip)
            CodeChip("MSU1.example.connection.code", {})
            MsSegmented(listOf("Dark", "Light", "System"), "Dark", {})
        }
    }
}

@Preview(name = "Foundation Dark", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun FoundationDarkPreview() = MsTheme(ThemeChoice.Dark, reducedMotion = true) { FoundationGallery() }

@Preview(name = "Foundation Light", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun FoundationLightPreview() = MsTheme(ThemeChoice.Light, reducedMotion = true) { FoundationGallery() }
