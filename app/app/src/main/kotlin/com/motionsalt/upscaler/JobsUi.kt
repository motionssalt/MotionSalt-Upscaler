
package com.motionsalt.upscaler

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import com.motionsalt.core.Pairing
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

@Composable
fun JobsPane(pair:Pairing,selected:String?,select:(String)->Unit,health:JSONObject?,latest:String?) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val prefs=remember{ctx.getSharedPreferences("msu_history",0)}
    var jobs by remember(pair.id){mutableStateOf(runCatching{JSONArray(prefs.getString(pair.id,"[]")?:"[]").rows()}.getOrDefault(emptyList()))}
    var problem by remember(pair.id){mutableStateOf("")}
    fun action(path:String,method:String="POST"){scope.launch{
        try{Api.call(pair,path,method);problem=""}catch(e:CancellationException){throw e}catch(e:Exception){problem=e.message.orEmpty()}
    }}
    LaunchedEffect(pair.id){while(isActive){
        try {val j=Api.call(pair,"/jobs").getJSONArray("jobs"); jobs=j.rows(); prefs.edit().putString(pair.id,j.toString()).apply()}
        catch(e:CancellationException){throw e}catch(_:Exception){}
        delay(2000)
    }}
    Text("Jobs and results",style=MaterialTheme.typography.titleLarge)
    val job=jobs.firstOrNull{it.optString("id")==selected} ?: jobs.firstOrNull()
    if(job!=null){
        val id=job.getString("id");val state=job.optString("state");val path="/jobs/$id"
        Text("Job $id · $state", style=MaterialTheme.typography.titleMedium)
        val p=job.optJSONObject("progress")
        if(p!=null){
            val percent=p.optDouble("pct",0.0).toFloat().coerceIn(0f,100f)
            LinearProgressIndicator(progress={percent/100f},modifier=Modifier.fillMaxWidth())
            Text("%.1f%% · elapsed %.0f s".format(percent,p.optDouble("elapsed_s",0.0)))
            if(!p.isNull("frame"))Text("${p.optInt("frame")}/${p.optInt("frames")} frames · %.1f fps · ETA %.0f s".format(p.optDouble("fps",0.0),p.optDouble("eta_s",0.0)))
        }
        job.optJSONArray("stages")?.rows()?.forEach{Text("${it.optString("title")} — ${it.optString("state")}",style=MaterialTheme.typography.bodySmall)}
        if(state=="running"||state=="queued"){
            val w=job.optJSONObject("watchdog");val s=w?.optString("state")?:"idle"
            val color=when(s){"working"->Color(0xFF22AA85);"quiet"->Color(0xFFB46B00);"stalled","dead"->MaterialTheme.colorScheme.error;else->MaterialTheme.colorScheme.onSurface}
            Text("${s.replaceFirstChar{it.uppercase()}} · last activity %.0f s ago".format(w?.optDouble("since_output_s",0.0)?:0.0),color=color)
            health?.optJSONObject("gpu")?.let{Text("GPU ${it.optInt("util")}% · ${it.optInt("temp_c")} °C")}
            latest?.let{Text(it,style=MaterialTheme.typography.bodySmall)}
            OutlinedButton(onClick={action("$path/cancel")}){Text("Cancel job")}
        }
        job.optJSONObject("error")?.let{Text(it.optString("message"),color=MaterialTheme.colorScheme.error)}
        if(state=="completed")job.optJSONObject("output")?.let{ResultPane(pair,id,it)}
        if(state !in listOf("running","queued")) {
            var confirm by remember(id){mutableStateOf(false)}
            TextButton(onClick={confirm=true}){Text("Delete from Colab")}
            if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("Delete job output")},text={Text("This removes the Colab copy, not files already saved on your phone.")},confirmButton={TextButton(onClick={confirm=false;action(path,"DELETE")}){Text("Delete")}},dismissButton={TextButton(onClick={confirm=false}){Text("Keep")}})
        }
    }
    if(problem.isNotBlank())Text(problem,color=MaterialTheme.colorScheme.error)
    HorizontalDivider();Text("History",style=MaterialTheme.typography.titleMedium)
    if(jobs.isEmpty())Text("No jobs in this session")
    jobs.take(30).forEach{j->TextButton(onClick={select(j.optString("id"))}){Text("${j.optString("id")} · ${j.optString("state")} · ${j.optJSONObject("output")?.optString("filename").orEmpty()}")}}
}

@Composable
@androidx.annotation.OptIn(UnstableApi::class)
private fun ResultPane(pair:Pairing,id:String,meta:JSONObject){
    val ctx=LocalContext.current;val scope=rememberCoroutineScope()
    val path="/jobs/$id";val mime=meta.optString("mime","application/octet-stream")
    var temp by remember(id){mutableStateOf<JSONObject?>(null)}
    var problem by remember(id){mutableStateOf("")}
    var confirm by remember(id){mutableStateOf(false)}
    val all by Downloads.states.collectAsState()
    val transfer=all[Downloads.key(pair,id)]
    val saved=transfer?.uri?:Downloads.saved(ctx,pair,id)
    val selectFolder=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()){uri->
        if(uri!=null)runCatching{Downloads.folder(ctx,uri);problem="Download folder saved"}.onFailure{problem="Could not use this folder"}
    }
    if(meta.optString("kind")=="video"){
        val player=remember(pair.id,id){
            val source=OkHttpDataSource.Factory(Api.http).setDefaultRequestProperties(mapOf("Authorization" to "Bearer ${pair.token}"))
            ExoPlayer.Builder(ctx).setMediaSourceFactory(DefaultMediaSourceFactory(source)).build().apply{setMediaItem(MediaItem.fromUri(pair.url+"/api/v1$path/output"));prepare()}
        }
        DisposableEffect(player){onDispose{player.release()}}
        AndroidView(factory={PlayerView(it).apply{this.player=player}},modifier=Modifier.fillMaxWidth().height(220.dp),update={it.player=player})
        Text("Some device codecs cannot preview FFV1 or ProRes. Download the original to play it in a compatible app.",style=MaterialTheme.typography.bodySmall)
    }else{
        var bitmap by remember(id){mutableStateOf<ImageBitmap?>(null)}
        LaunchedEffect(id){bitmap=image(pair,"$path/thumbnail")}
        bitmap?.let{Image(it,"Upscaled image",modifier=Modifier.fillMaxWidth().height(210.dp))}
    }
    OutlinedButton(onClick={selectFolder.launch(null)}){Text("Choose download folder")}
    Button(enabled=transfer?.running!=true,onClick={
        if(Build.VERSION.SDK_INT<29&&ctx.getSharedPreferences("msu_downloads",0).getString("folder",null)==null)selectFolder.launch(null)
        else runCatching{Downloads.start(ctx,id)}.onFailure{problem="Could not start the Android download service"}
    }){Text(if(transfer!=null&&!transfer.running&&saved==null)"Resume download" else "Download")}
    transfer?.let{d->LinearProgressIndicator(progress={d.progress/100f},modifier=Modifier.fillMaxWidth());Text(d.message)}
    if(saved!=null){
        Row{TextButton(onClick={runCatching{ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(saved,mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))}.onFailure{problem="No installed app can open this format"}}){Text("Open")}
            TextButton(onClick={ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM,saved).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),"Share result"))}){Text("Share")}}
    }
    LaunchedEffect(pair.id,id){while(isActive){
        try{temp=Api.call(pair,"$path/temp-link")}catch(e:CancellationException){throw e}catch(_:Exception){}
        delay(2200)
    }}
    val t=temp; val state=t?.optString("state")?:"idle"
    OutlinedButton(enabled=state!="uploading"&&state!="ready",onClick={confirm=true}){Text("Create temp link")}
    if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text("Upload to a temporary file host")},text={Text("Anyone with the link can access the result until it expires. Use Download to keep it private to your device.")},
        confirmButton={TextButton(onClick={confirm=false;scope.launch{try{temp=Api.call(pair,"$path/temp-link","POST")}catch(e:CancellationException){throw e}catch(e:Exception){problem=e.message.orEmpty()}}}){Text("Upload")}},
        dismissButton={TextButton(onClick={confirm=false}){Text("Cancel")}})
    if(state=="uploading"){
        val pct=t?.optJSONObject("progress")?.optDouble("pct",0.0)?:0.0
        LinearProgressIndicator(progress={(pct/100).toFloat().coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth());Text("Uploading temporary link · %.0f%%".format(pct))
    }
    if(state=="failed")Text(t?.optString("error").orEmpty(),color=MaterialTheme.colorScheme.error)
    if(state=="ready"&&t!=null){
        val url=t.optString("url");Text("$url\nExpires in ${t.optString("expires_in")}")
        Row{TextButton(onClick={ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Temporary link",url))}){Text("Copy link")}
            TextButton(onClick={ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,url),"Share temporary link"))}){Text("Share link")}}
    }
    if(problem.isNotBlank())Text(problem,style=MaterialTheme.typography.bodySmall)
}
