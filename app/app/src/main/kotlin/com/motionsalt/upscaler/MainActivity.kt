package com.motionsalt.upscaler

import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.app.Application
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.motionsalt.core.COLAB_NOTEBOOK
import com.motionsalt.core.Pairing
import com.motionsalt.core.Protocol
import kotlinx.coroutines.*
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    private val model: SessionModel by viewModels()
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        val incoming=intent.dataString
        if(incoming!=null)model.connect(incoming) else if(model.pairing==null)model.reconnect()
        setContent { MotionSalt(model) }
    }
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.dataString?.let(model::connect)
    }
}

class SessionModel(app: Application): AndroidViewModel(app) {
    private val preferences=app.getSharedPreferences("msu_private",0)
    var code by mutableStateOf("")
    private var saved=preferences.getString("last_code",null)
    val hasLast get()=saved!=null
    var pairing by mutableStateOf<Pairing?>(null); private set
    var health by mutableStateOf<JSONObject?>(null); private set
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false); private set
    var theme by mutableStateOf(preferences.getString("theme","Dark")?:"Dark"); private set
    private var poll: Job?=null
    fun selectTheme(t: String) { theme=t; preferences.edit().putString("theme",t).apply() }
    fun reconnect() { saved?.let(::connect) }
    fun disconnect() { poll?.cancel(); pairing=null; health=null; error=null; busy=false }
    fun connect(raw: String) {
        val next=runCatching{Protocol.parse(raw)}.getOrElse { error="Invalid connection code. Copy the whole MSU1 code from Colab."; return }
        if (!next.url.startsWith("https://")) { error="Connection requires a secure HTTPS tunnel."; return }
        poll?.cancel()
        error=null; busy=true
        poll=viewModelScope.launch {
            while (isActive) {
                try {
                    val status=Api.call(next,"/health")
                    if (status.optString("session_id")!=next.id) throw ApiFailure("Wrong Colab session. Copy a fresh connection code.")
                    Protocol.compatibility(status.optString("api_version"),status.optString("min_app_version"),BuildConfig.VERSION_NAME)?.let { throw ApiFailure(it) }
                    pairing=next; health=status; error=null
                    if(saved!=raw) { saved=raw; preferences.edit().putString("last_code",raw).apply() }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error=e.message ?: "Could not connect"; if(pairing!=next) break }
                finally { busy=false }
                delay(3500)
            }
        }
    }
}

@Composable
private fun MotionSalt(model: SessionModel) {
    val dark=when(model.theme){"Light"->false;"System"->isSystemInDarkTheme();else->true}
    MaterialTheme(colorScheme=if(dark) darkColorScheme(primary=Color(0xFF82F6DF)) else lightColorScheme(primary=Color(0xFF005B51))) {
        Surface(Modifier.fillMaxSize()) { Column(Modifier.safeDrawingPadding().padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement=Arrangement.spacedBy(12.dp)) {
            Text("MotionSalt Upscaler",style=MaterialTheme.typography.headlineMedium)
            val pair=model.pairing
            if(pair==null) Connect(model) else {
                SessionHome(model)
                SelfTestPane(pair)
                val appContext=LocalContext.current.applicationContext
                val store=remember(appContext){SessionLogs(appContext)}
                val ctx=LocalContext.current
                val prefs=remember{ctx.getSharedPreferences("msu_private",0)}
                var selected by remember(pair.id){mutableStateOf(prefs.getString("job:"+pair.id,null))}
                var page by remember(pair.id){mutableStateOf(if(model.health?.isNull("active_job")==false) "Jobs" else "Setup") }
                var latest by remember(pair.id){mutableStateOf<String?>(null)}
                LaunchedEffect(pair.id,page){if(page!="Setup")collectSession(pair,store){batch->withContext(Dispatchers.Main){batch.lastOrNull{it.kind!="heartbeat"}?.let{latest=it.message}}}}
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){for(label in listOf("Setup","New job","Jobs")) FilterChip(page==label,{page=label},{Text(label)})}
                when(page){
                    "New job"-> NewJob(pair){id->selected=id;prefs.edit().putString("job:"+pair.id,id).apply();Monitor.start(ctx);page="Jobs"}
                    "Jobs"-> JobsPane(pair,selected,{id->selected=id;prefs.edit().putString("job:"+pair.id,id).apply()},model.health,latest)
                    else-> SetupAndLogs(pair,store)
                }
            }
            HorizontalDivider()
            Text("Appearance",style=MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) { listOf("Dark","Light","System").forEach { label ->
                FilterChip(selected=model.theme==label,onClick={model.selectTheme(label)},label={Text(label)})
            } }
            BackgroundSettings()
            Text("Version ${BuildConfig.VERSION_NAME}",style=MaterialTheme.typography.bodySmall)
        } }
    }
}

@Composable
private fun Connect(model: SessionModel) {
    val ctx=LocalContext.current
    Text("1. Open the Colab notebook")
    Button(onClick={ctx.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(COLAB_NOTEBOOK)))},modifier=Modifier.fillMaxWidth()){Text("Go to Colab")}
    Text("2. Run the cell. Select a T4 GPU runtime if prompted.")
    Text("3. Tap Continue to App in Colab, or paste the pairing code here.")
    OutlinedTextField(model.code,{model.code=it},label={Text("Connection code")},modifier=Modifier.fillMaxWidth())
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick={
            val clip=ctx.getSystemService(ClipboardManager::class.java)
            model.code=clip.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
        }) {Text("Paste")}
        OutlinedButton(onClick={
            runCatching { GmsBarcodeScanning.getClient(ctx).startScan()
                .addOnSuccessListener { value -> value.rawValue?.let(model::connect) }
                .addOnFailureListener { model.error="QR scanner unavailable. Paste the code instead." } }
                .onFailure {model.error="QR scanner unavailable. Paste the code instead."}
        }) { Text("Scan QR") }
    }
    Button(onClick={model.connect(model.code)},enabled=!model.busy && model.code.isNotBlank()){Text(if(model.busy) "Connecting" else "Connect")}
    if(model.hasLast) TextButton(onClick=model::reconnect,enabled=!model.busy){Text("Reconnect last session")}
    model.error?.let { Text(it,color=MaterialTheme.colorScheme.error) }
}

@Composable
private fun SessionHome(model: SessionModel) {
    val health=model.health ?: return
    Text(if(model.error==null) "Colab session connected" else "Colab session unavailable", style=MaterialTheme.typography.titleLarge)
    model.error?.let{Text(it,color=MaterialTheme.colorScheme.error)}
    val gpu=health.optJSONObject("gpu")
    Text(if(gpu==null) "No GPU detected. Choose T4 in Colab for normal processing." else "GPU: ${gpu.optString("name")} · ${gpu.optInt("mem_total_mb")} MB")
    Text("Setup: ${health.optJSONObject("setup")?.optString("state") ?: "idle"}")
    Text("Engine: ${health.optJSONObject("engine")?.optString("state") ?: "unloaded"}")
    if(!health.isNull("active_job")) Text("Active job: ${health.optString("active_job")}")
    OutlinedButton(onClick=model::disconnect){Text("Pair a different session")}
}
