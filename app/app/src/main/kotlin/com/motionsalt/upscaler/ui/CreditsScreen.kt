package com.motionsalt.upscaler.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.ui.components.*

val CREDIT_LINKS = listOf(
    R.string.credits_telegram to "https://t.me/kzm_fx_upscaler",
    R.string.credits_tiktok to "https://www.tiktok.com/@kzm.fx",
    R.string.credits_links to "https://guns.lol/kzm.fx",
)

@Composable
fun CreditsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        AppTopBar(stringResource(R.string.credits_title), onBack = onBack)
        CenteredColumn {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                MsCard {
                    CardTitle("KZM.FX")
                    Text(stringResource(R.string.credits_body), style = MaterialTheme.typography.bodyLarge)
                    CREDIT_LINKS.forEach { (label, url) ->
                        MsButton(stringResource(label), { openUrl(ctx, url) }, Modifier.fillMaxWidth().testTag("credit_$url"), BtnStyle.Tonal, MsIcons.OpenInNew)
                        Text(url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
