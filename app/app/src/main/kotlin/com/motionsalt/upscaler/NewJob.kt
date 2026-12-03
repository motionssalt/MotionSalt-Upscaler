package com.motionsalt.upscaler

import android.content.ClipboardManager
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.motionsalt.core.Pairing
import com.motionsalt.core.Settings
import kotlin.math.roundToInt
import kotlinx.coroutines.*
import org.json.JSONObject

internal suspend fun image(pair:Pairing,path:String): ImageBitmap? = withContext(Dispatchers.IO) {
    runCatching {Api.http.newCall(Api.request(pair,path).build()).execute().use { r ->
        if(!r.isSuccessful) null else r.body?.byteStream()?.let{BitmapFactory.decodeStream(it)?.asImageBitmap()}
    }}.getOrNull()
}

@Composable
fun NewJob(pair:Pairing, onStart:(String)->Unit) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    var url by remember(pair.id){mutableStateOf("")}
    var source by remember(pair.id){mutableStateOf<JSONObject?>(null)}
    var preview by remember(pair.id){mutableStateOf<JSONObject?>(null)}
    var schema by remember(pair.id){mutableStateOf<JSONObject?>(null)}
    var params by remember(pair.id){mutableStateOf(JSONObject())}
    var problem by remember(pair.id){mutableStateOf("")}
    var t by remember(pair.id){mutableFloatStateOf(0f)}
    var loading by remember(pair.id){mutableStateOf(false)}
    val sid=source?.optString("id")
    val pid=preview?.optString("id")
    LaunchedEffect(pair.id){
        try {val s=Api.call(pair,"/capabilities");schema=s;params=Settings.defaults(s)}
        catch(e:CancellationException){throw e} catch(e:Exception){problem=e.message.orEmpty()}
    }
    LaunchedEffect(sid){ if(sid!=null) pollState(pair,"/sources/$sid",setOf("ready","failed")){source=it} }
    LaunchedEffect(pid){ if(pid!=null) pollState(pair,"/previews/$pid",setOf("done","failed")){preview=it} }
    fun launch(block:suspend ()->Unit) {scope.launch {
        loading=true;problem=""
        try {block()} catch(e:CancellationException){throw e} catch(e:Exception){problem=e.message.orEmpty()} finally {loading=false}
    }}
    Text("New job",style=MaterialTheme.typography.titleLarge)
    OutlinedTextField(url,{url=it},label={Text("Public media link")},singleLine=true,modifier=Modifier.fillMaxWidth())
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick={url=ctx.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()}){Text("Paste")}
        Button(enabled=!loading&&url.isNotBlank(),onClick={launch{
            preview=null;t=0f;source=Api.call(pair,"/sources","POST",JSONObject().put("url",url.trim()))
        }}){Text("Load source")}
    }
    source?.let{ s ->
        Text("Source: ${s.optString("state")}")
        s.optJSONObject("progress")?.let{p->if(!p.isNull("pct")) LinearProgressIndicator(progress={(p.optDouble("pct",0.0)/100).toFloat().coerceIn(0f,1f)},modifier=Modifier.fillMaxWidth())}
        s.optJSONObject("error")?.let{Text(it.optString("message"),color=MaterialTheme.colorScheme.error)}
    }
    val meta=source?.optJSONObject("meta")
    if(meta!=null&&sid!=null){
        val fps=meta.optDouble("fps",0.0)
        val max=(meta.optDouble("duration_s",0.0)-(if(fps>0) 1/fps else .05)).toFloat().coerceAtLeast(0f)
        Text("${meta.optInt("width")} × ${meta.optInt("height")} · ${meta.optString("codec")} · ${meta.optLong("size_bytes")/1024} KiB")
        if(max>0){Text("Frame time %.2f s".format(t)); Slider(t,{t=it},valueRange=0f..max)}
        var original by remember(sid){mutableStateOf<ImageBitmap?>(null)}
        LaunchedEffect(sid,t){delay(240);original=image(pair,"/sources/$sid/frame?t=$t")}
        val done=preview?.optString("state")=="done"
        var before by remember(pid){mutableStateOf<ImageBitmap?>(null)}
        var after by remember(pid){mutableStateOf<ImageBitmap?>(null)}
        LaunchedEffect(pid,done){ if(done&&pid!=null){before=image(pair,"/previews/$pid/before");after=image(pair,"/previews/$pid/image")} }
        Compare(if(done)before?:original else original,if(done)after else null)
        Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
            OutlinedButton(enabled=!loading&&schema!=null,onClick={launch{preview=Api.call(pair,"/sources/$sid/preview","POST",JSONObject().put("t",t.toDouble()).put("params",params))}}){Text("Preview")}
            Button(enabled=!loading&&schema!=null,onClick={launch{val j=Api.call(pair,"/jobs","POST",JSONObject().put("source_id",sid).put("params",params));onStart(j.getString("id"))}}){Text("Start job")}
        }
        preview?.let{p->
            Text("Preview: ${p.optString("state")}")
            p.optJSONObject("error")?.let{Text(it.optString("message"),color=MaterialTheme.colorScheme.error)}
            p.optJSONArray("notes")?.let{a->for(i in 0 until a.length())Text(a.getString(i),style=MaterialTheme.typography.bodySmall)}
        }
    }
    schema?.let{SettingPane(it,params,meta?.optString("kind")){params=it}}
    if(problem.isNotBlank()) Text(problem,color=MaterialTheme.colorScheme.error)
}

private suspend fun pollState(pair:Pairing,path:String,finished:Set<String>,set:(JSONObject)->Unit) {
    while(currentCoroutineContext().isActive) {
        try {val s=Api.call(pair,path);set(s);if(s.optString("state") in finished) return}
        catch(e:CancellationException){throw e} catch(_:Exception){}
        delay(1250)
    }
}

@Composable
private fun Compare(before:ImageBitmap?,after:ImageBitmap?) {
    before?:return
    var split by remember{mutableFloatStateOf(.5f)}
    var zoom by remember{mutableFloatStateOf(1f)}
    var pan by remember{mutableStateOf(Offset.Zero)}
    val transform=rememberTransformableState{z,p,_->zoom=(zoom*z).coerceIn(1f,5f);pan=if(zoom==1f)Offset.Zero else pan+p}
    Canvas(Modifier.fillMaxWidth().height(210.dp).transformable(transform)){
        val ratio=minOf(size.width/before.width,size.height/before.height)
        val w=(before.width*ratio).roundToInt().coerceAtLeast(1)
        val h=(before.height*ratio).roundToInt().coerceAtLeast(1)
        val origin=IntOffset(((size.width-w)/2).roundToInt(),((size.height-h)/2).roundToInt())
        withTransform({translate(pan.x,pan.y);scale(zoom,zoom,center)}) {
            drawImage(before,dstOffset=origin,dstSize=IntSize(w,h))
        }
        if(after!=null) clipRect(left=size.width*split){
            withTransform({translate(pan.x,pan.y);scale(zoom,zoom,center)}){
                drawImage(after,dstOffset=origin,dstSize=IntSize(w,h))
            }
        }
    }
    if(after!=null){Text("Before / after");Slider(split,{split=it})}
}

@Composable
private fun SettingPane(schema:JSONObject,values:JSONObject,kind:String?,set:(JSONObject)->Unit) {
    val ctx=LocalContext.current
    val prefs=remember{ctx.getSharedPreferences("msu_presets",0)}
    var name by remember{mutableStateOf("")}
    var selected by remember{mutableStateOf("")}
    var presetNames by remember{mutableStateOf(prefs.all.keys.sorted())}
    val defaults=remember(schema){Settings.defaults(schema)}
    fun put(key:String,value:Any){set(JSONObject(values.toString()).put(key,value))}
    Text("Settings",style=MaterialTheme.typography.titleLarge)
    Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
        TextButton(onClick={set(defaults)}){Text("Reset defaults")}
        if(presetNames.isNotEmpty()) Choice("My presets",selected,presetNames){p->selected=p;name=p;set(Settings.merge(defaults,JSONObject(prefs.getString(p,"{}")?:"{}")))}
    }
    OutlinedTextField(name,{name=it.take(48)},label={Text("Preset name")},singleLine=true,modifier=Modifier.fillMaxWidth())
    Row {
        TextButton(enabled=name.isNotBlank(),onClick={prefs.edit().putString(name.trim(),values.toString()).apply();presetNames=prefs.all.keys.sorted();selected=name.trim()}){Text("Save")}
        TextButton(enabled=selected.isNotBlank()&&name.isNotBlank()&&name!=selected,onClick={
            if(name.trim() !in presetNames){val saved=prefs.getString(selected,null);prefs.edit().remove(selected).putString(name.trim(),saved).apply();selected=name.trim();presetNames=prefs.all.keys.sorted()}
        }){Text("Rename")}
        TextButton(enabled=selected.isNotBlank(),onClick={prefs.edit().remove(selected).apply();presetNames=prefs.all.keys.sorted();selected="";name=""}){Text("Delete")}
    }
    val controls=schema.optJSONArray("controls")?.rows().orEmpty()
    for(group in schema.optJSONArray("groups")?.rows().orEmpty()) {
        val visible=controls.filter{c->c.optString("group")==group.optString("id")&&Settings.condition(c.optJSONObject("visible_when"),values)&&
            (kind==null||c.optString("applies_to") in listOf("both",kind))}
        if(visible.isEmpty()) continue
        Text(group.optString("title"),style=MaterialTheme.typography.titleMedium)
        for(c in visible){
            val key=c.getString("key");val label=c.getString("label");val enabled=Settings.condition(c.optJSONObject("enabled_when"),values)
            when(c.getString("type")) {
                "choice"->{val a=c.getJSONArray("options");Choice(label,values.optString(key),(0 until a.length()).map{a.getString(it)},enabled){put(key,it)}}
                "toggle"->Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text(label);Switch(values.optBoolean(key),{put(key,it)},enabled=enabled)}
                "slider"->{val min=c.getInt("min");val max=c.getInt("max");val v=values.optInt(key).coerceIn(min,max);Text("$label: $v");Slider(v.toFloat(),{put(key,it.roundToInt())},valueRange=min.toFloat()..max.toFloat(),enabled=enabled)}
            }
        }
    }
}

@Composable
private fun Choice(label:String,current:String,items:List<String>,enabled:Boolean=true,set:(String)->Unit){
    var menu by remember{mutableStateOf(false)}
    Box {
        OutlinedButton(enabled=enabled,onClick={menu=true}){Text(if(current.isBlank()) label else "$label: $current")}
        DropdownMenu(expanded=menu,onDismissRequest={menu=false}){items.forEach{v->DropdownMenuItem(text={Text(v)},onClick={menu=false;set(v)})}}
    }
}
