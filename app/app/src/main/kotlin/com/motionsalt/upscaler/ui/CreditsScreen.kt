package com.motionsalt.upscaler.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.ui.components.*
import com.motionsalt.upscaler.ui.theme.Ms
import com.motionsalt.upscaler.ui.theme.MsEyebrow
import com.motionsalt.upscaler.ui.theme.MsMonoSmall

val CREDIT_LINKS = listOf(
    R.string.credits_telegram to "https://t.me/kzm_fx_upscaler",
    R.string.credits_tiktok to "https://www.tiktok.com/@kzm.fx",
    R.string.credits_links to "https://guns.lol/kzm.fx",
)

@Composable
fun CreditsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val mc = Ms.colors
    Column(Modifier.fillMaxSize().background(cs.background)) {
        AppTopBar(stringResource(R.string.credits_title), onBack = onBack)
        CenteredColumn {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HeroCard {
                    Column(
                        Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MsIllustration(IllustrationKind.SparkleCrest, size = 88.dp, accent = cs.primary)
                        Text("MODEL CREATOR", style = MsEyebrow, color = cs.primary, textAlign = TextAlign.Center)
                        Text(
                            "KZM.FX",
                            style = MaterialTheme.typography.displaySmall,
                            color = cs.onSurface,
                            textAlign = TextAlign.Center,
                        )
                        StatusPill("Proteus V3 · Kroteus V15.5", Tone.Info)
                        Text(
                            stringResource(R.string.credits_body),
                            style = MaterialTheme.typography.bodyLarge,
                            color = cs.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                SectionHeader("OFFICIAL LINKS")
                CREDIT_LINKS.forEach { (label, url) ->
                    MsCard(
                        onClick = { openUrl(ctx, url) },
                        modifier = Modifier.testTag("credit_$url"),
                        padding = 16.dp,
                        cornerRadius = 18.dp,
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(cs.primaryContainer.copy(alpha = 0.72f))
                                    .border(1.dp, mc.heroBorder, RoundedCornerShape(12.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(MsIcons.OpenInNew, null, Modifier.size(18.dp), tint = cs.primary)
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(stringResource(label), style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                                Text(url, style = MsMonoSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }

                MsCard(container = cs.surfaceContainerLow, padding = 16.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BrandMark(40)
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("MOTIONSALT", style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                            Text(
                                "Independent mobile video studio built around the model.",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
