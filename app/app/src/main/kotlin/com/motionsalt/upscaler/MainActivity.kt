package com.motionsalt.upscaler

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.motionsalt.upscaler.ui.components.*
import com.motionsalt.upscaler.ui.theme.MsTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { MsTheme { Surface(Modifier.fillMaxSize()) { Column(Modifier.safeDrawingPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            MsProgress(0.4f); MsProgress(null); MsLoading(); MsButton("Probe", {}, loading = true, loadingText = "Loading")
        } } } }
    }
}
