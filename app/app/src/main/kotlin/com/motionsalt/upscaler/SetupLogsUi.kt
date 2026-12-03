package com.motionsalt.upscaler

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.motionsalt.core.LogEvent
import com.motionsalt.core.Pairing
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

internal fun JSONArray.rows() = (0 until length()).mapNotNull { optJSONObject(it) }

@Composable
fun SetupAndLogs(pair:Pairing, store:SessionLogs) {
    var tab by remember(pair.id){mutableStateOf("Setup")}
    var latest by remember(pair.id){mutableStateOf<LogEvent?>(null)}
    var beat by remember(pair.id){mutableStateOf<LogEvent?>(null)}
    var tick by remember(pair.id){mutableLongStateOf(0)}
    LaunchedEffect(pair.id) {
        collectSession(pair,store){ batch ->
            withContext(Dispatchers.Main) {
                batch.lastOrNull{it.kind=="heartbeat"}?.let{beat=it}
                batch.lastOrNull{it.kind!="heartbeat"}?.let{latest=it}
                tick=batch.last().seq
            }
        }
    }
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        for(name in listOf("Setup","Logs")) FilterChip(selected=name==tab,onClick={tab=name},label={Text(name)})
    }
    if(tab=="Setup") SetupPane(pair,latest,beat) else LogPane(pair.id,store,tick,beat)
}

@Composable
private fun SetupPane(pair:Pairing,latest:LogEvent?,beat:LogEvent?) {
    val context=LocalContext.current
    var status by remember(pair.id){mutableStateOf<JSONObject?>(null)}
    var message by remember(pair.id){mutableStateOf("")}
    val scope=rememberCoroutineScope()
    LaunchedEffect(pair.id) {
        while(isActive) {
            try {status=Api.call(pair,"/setup/status")} catch(e:CancellationException){throw e} catch(_:Exception){}
            delay(1700)
        }
    }
    val s=status
    Text("Colab setup",style=MaterialTheme.typography.titleLarge)
    LinearProgressIndicator(progress={((s?.optDouble("percent",0.0)?:0.0)/100).toFloat().coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth())
    val state=s?.optString("state")?:"idle"
    fun action(path:String,body:JSONObject=JSONObject()) {scope.launch {
        try {status=Api.call(pair,path,"POST",body);message="";Monitor.start(context)} catch(e:CancellationException){throw e} catch(e:Exception){message=e.message.orEmpty()}
    }}
    s?.optJSONArray("steps")?.rows()?.forEach { step ->
        Text("${step.optString("title")} — ${step.optString("state")} · ${step.optInt("percent")}%",style=MaterialTheme.typography.titleSmall)
        if(step.optString("message").isNotBlank()) Text(step.optString("message"),style=MaterialTheme.typography.bodySmall)
        if(!step.isNull("speed_bps")) Text("%.1f MiB/s".format(step.optDouble("speed_bps")/1048576),style=MaterialTheme.typography.bodySmall)
        step.optJSONArray("sub")?.rows()?.forEach { sub -> Text("  ${sub.optString("title")}: ${sub.optString("state")}",style=MaterialTheme.typography.labelSmall) }
        if(step.optString("state")=="failed") OutlinedButton(onClick={action("/setup/retry",JSONObject().put("step",step.optString("id")))}){Text("Retry this step")}
    }
    if(state=="idle") Button(onClick={action("/setup/start")}){Text("Start setup")}
    if(message.isNotBlank()) Text(message,color=MaterialTheme.colorScheme.error)
    latest?.let{Text("Latest: ${it.message}",style=MaterialTheme.typography.bodySmall)}
    beat?.let{Text(it.message,style=MaterialTheme.typography.bodySmall)}
}

@Composable
private fun LogPane(id:String,store:SessionLogs,tick:Long,beat:LogEvent?) {
    var filter by remember(id){mutableStateOf(LogFilter())}
    var rows by remember(id){mutableStateOf<List<LogEvent>>(emptyList())}
    var older by remember(id){mutableStateOf<List<LogEvent>>(emptyList())}
    var follow by remember(id){mutableStateOf(true)}
    var notice by remember(id){mutableStateOf("")}
    val list=rememberLazyListState()
    val scope=rememberCoroutineScope()
    val ctx=LocalContext.current
    val date=remember{SimpleDateFormat("HH:mm:ss",Locale.ROOT)}
    val export=rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")){ uri ->
        if(uri!=null) scope.launch(Dispatchers.IO){
            runCatching {ctx.contentResolver.openOutputStream(uri)?.let{store.write(id,filter,it)}}
                .onSuccess{withContext(Dispatchers.Main){notice="Log exported"}}
                .onFailure{withContext(Dispatchers.Main){notice="Could not export log"}}
        }
    }
    LaunchedEffect(id,filter){older=emptyList()}
    LaunchedEffect(id,filter,tick){
        delay(170)
        rows=withContext(Dispatchers.IO){store.page(id,filter)}
        if(follow&&rows.isNotEmpty()) list.scrollToItem((older.size+rows.size-1).coerceAtLeast(0))
    }
    Text("Session logs",style=MaterialTheme.typography.titleLarge)
    if(!filter.beats) beat?.let{Text(it.message, style=MaterialTheme.typography.bodySmall)}
    OutlinedTextField(filter.query,{filter=filter.copy(query=it)},label={Text("Search messages")},singleLine=true,modifier=Modifier.fillMaxWidth())
    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(filter.level,{filter=filter.copy(level=it.lowercase())},label={Text("Level")},singleLine=true,modifier=Modifier.weight(1f))
        OutlinedTextField(filter.source,{filter=filter.copy(source=it.lowercase())},label={Text("Source")},singleLine=true,modifier=Modifier.weight(1f))
        OutlinedTextField(filter.stage,{filter=filter.copy(stage=it)},label={Text("Stage")},singleLine=true,modifier=Modifier.weight(1f))
    }
    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
        FilterChip(filter.beats,{filter=filter.copy(beats=!filter.beats)},{Text("Heartbeats")})
        FilterChip(follow,{follow=!follow},{Text("Follow latest")})
    }
    Row {
        TextButton(onClick={scope.launch {
            val seq=(older.firstOrNull()?:rows.firstOrNull())?.seq ?: return@launch
            val page=withContext(Dispatchers.IO){store.page(id,filter,before=seq)}
            follow=false
            if(page.isNotEmpty()) older=(page+older).takeLast(5000) else notice="No earlier matching events"
        }}){Text("Older")}
        TextButton(onClick={follow=true;older=emptyList();if(rows.isNotEmpty()) scope.launch{list.scrollToItem(rows.lastIndex)}}){Text("Jump to latest")}
    }
    LazyColumn(Modifier.height(360.dp).fillMaxWidth(),state=list,verticalArrangement=Arrangement.spacedBy(4.dp)) {
        items((older+rows).distinctBy {it.seq},key={it.seq}){e ->
            val color=when(e.level){"error"->MaterialTheme.colorScheme.error;"warn"->Color(0xFFB46B00);"success"->MaterialTheme.colorScheme.primary;else->MaterialTheme.colorScheme.onSurface}
            Text("${date.format(Date((e.ts*1000).toLong()))} · ${e.level} · ${e.source} / ${e.stage}\n${e.message}",color=color,style=MaterialTheme.typography.labelSmall)
        }
    }
    Row {
        TextButton(onClick={ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("MotionSalt log",rows.takeLast(200).joinToString("\n"){it.line()}));notice="Copied latest matching lines"}){Text("Copy")}
        TextButton(onClick={ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,rows.takeLast(200).joinToString("\n"){it.line()}.takeLast(80000)),"Share session log"))}){Text("Share")}
        TextButton(onClick={export.launch("motionsalt-$id.txt")}){Text("Export")}
    }
    if(notice.isNotBlank()) Text(notice,style=MaterialTheme.typography.bodySmall)
}

@Composable
fun SelfTestPane(pair:Pairing) {
    var test by remember(pair.id){mutableStateOf<JSONObject?>(null)}
    var notice by remember(pair.id){mutableStateOf("")}
    val scope=rememberCoroutineScope()
    LaunchedEffect(pair.id){while(isActive){
        try {test=Api.call(pair,"/selftest")}catch(e:CancellationException){throw e}catch(_:Exception){}
        delay(2100)
    }}
    OutlinedButton(enabled=test?.optString("state")!="running",onClick={scope.launch{
        try{test=Api.call(pair,"/selftest","POST");notice=""}catch(e:CancellationException){throw e}catch(e:Exception){notice=e.message.orEmpty()}
    }}){Text("Run Colab self-test")}
    if(notice.isNotBlank())Text(notice,color=MaterialTheme.colorScheme.error)
    test?.let{r->
        if(r.optString("state")!="idle")Text(r.optString("summary").ifBlank{"Self-test: ${r.optString("state")}"})
        r.optJSONArray("checks")?.rows()?.forEach{c->Text("${c.optString("title")} — ${c.optString("state")}: ${c.optString("message")}",style=MaterialTheme.typography.bodySmall)}
    }
}
