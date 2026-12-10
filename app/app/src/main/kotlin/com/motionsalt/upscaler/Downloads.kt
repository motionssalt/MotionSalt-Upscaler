package com.motionsalt.upscaler

import android.app.*
import android.content.*
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.motionsalt.core.Pairing
import com.motionsalt.core.Protocol
import com.motionsalt.core.RangeResume
import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

private const val DOWNLOAD_PREFS="msu_downloads"

data class DownloadState(val progress:Int,val message:String,val uri:Uri?=null,val running:Boolean=false)

class Downloads:Service() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val prefs get()=getSharedPreferences(DOWNLOAD_PREFS,0)
    private val manager get()=getSystemService(NotificationManager::class.java)
    private var task:Job?=null
    private var runningKey:String?=null
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        manager.createNotificationChannel(NotificationChannel("msu_download","Result downloads",NotificationManager.IMPORTANCE_LOW))
        val id=intent?.getStringExtra("job")?:prefs.getString("pending_job",null)
        val raw=getSharedPreferences("msu_private",0).getString("last_code",null)
        val pair=raw?.let{runCatching{Protocol.parse(it)}.getOrNull()}
        if(pair==null||id==null||!id.matches(Regex("[0-9a-f]{16}"))){stopSelf();return START_NOT_STICKY}
        val key="${pair.id}:$id"
        if(task?.isActive==true) {
            if(runningKey!=key) set(key,DownloadState(0,"Another download is running. Try again after it finishes."))
            return START_REDELIVER_INTENT
        }
        runningKey=key
        startForeground(421,notification(0,"Preparing download"))
        prefs.edit().putString("pending_job",id).apply()
        task=scope.launch {
            try {
                // The address can change mid-download: re-read the saved session and resume with Range.
                var attempt=0
                var done:Pair<JSONObject,Uri>?=null
                while(done==null) {
                    val current=getSharedPreferences("msu_private",0).getString("last_code",null)
                        ?.let{runCatching{Protocol.parse(it)}.getOrNull()}?.takeIf{it.id==pair.id} ?: pair
                    try {
                        val info=Api.call(current,"/jobs/$id").getJSONObject("output")
                        done=info to withContext(Dispatchers.IO){download(current,id,key,info)}
                    } catch(e:CancellationException){throw e}
                    catch(e:Exception){
                        val transient=e is java.io.IOException || (e is ApiFailure && (e.offline || e.http in listOf(502,503,504,530)))
                        if(!transient || ++attempt>=30) throw e
                        set(key,DownloadState(0,"Reconnecting…",running=true));delay(10_000)
                    }
                }
                val (output,uri)=done
                prefs.edit().remove("pending_job").putString("uri:$key",uri.toString()).apply()
                set(key,DownloadState(100,"Saved to device",uri))
                manager.notify(422,notification(100,"Download complete",uri,output.optString("mime","application/octet-stream")))
            }catch(e:CancellationException){throw e}
            catch(e:Exception){set(key,DownloadState(0,e.message.orEmpty().take(240).ifBlank{"Download interrupted. Tap Resume download."}))}
            finally {stopForeground(STOP_FOREGROUND_REMOVE);stopSelf()}
        }
        return START_REDELIVER_INTENT
    }
    private suspend fun download(pair:Pairing,id:String,key:String,out:JSONObject):Uri {
        val bytes=out.getLong("size_bytes")
        val file=File(filesDir,"msu-${pair.id}-$id.part")
        val filename=out.optString("filename","MotionSalt-result").substringAfterLast('/').take(180)
        val mime=out.optString("mime","application/octet-stream")
        if(file.length()>bytes) file.delete()
        val offset=file.length()
        if(offset!=bytes){
            val req=Api.request(pair,"/jobs/$id/output").header("Accept-Encoding","identity")
            if(offset>0){req.header("Range","bytes=$offset-");prefs.getString("etag:$key",null)?.let{req.header("If-Range",it)}}
            Api.http.newCall(req.build()).execute().use{ res ->
                if(res.code!=200&&res.code!=206) throw IllegalStateException("Download unavailable (HTTP ${res.code}); keep the Colab cell running.")
                val append=RangeResume.append(res.code,offset,bytes,res.header("Content-Range"))
                prefs.edit().putString("etag:$key",res.header("ETag")).apply()
                val body=res.body ?: error("Empty output")
                body.byteStream().use{input->
                    java.io.FileOutputStream(file,append).use{ sink ->
                        val buffer=ByteArray(128*1024);var written=if(append)offset else 0L;var last=-1
                        while(true){
                            currentCoroutineContext().ensureActive()
                            val n=input.read(buffer);if(n<0)break
                            written+=n
                            require(written<=bytes){"Server output exceeded expected size"}
                            sink.write(buffer,0,n)
                            val percent=(written*100/bytes).toInt()
                            if(percent!=last){last=percent;set(key,DownloadState(percent,"Downloading · $percent%",running=true));manager.notify(421,notification(percent,"Downloading result"))}
                        }
                    }
                }
            }
        }
        RangeResume.verify(file.length(),bytes)
        set(key,DownloadState(100,"Saving result",running=true))
        val result=publish(file,filename,mime)
        file.delete();prefs.edit().remove("etag:$key").apply()
        return result
    }
    private fun publish(file:File,name:String,mime:String):Uri {
        val resolver=contentResolver
        val tree=prefs.getString("folder",null)?.let(Uri::parse)
        var pending=false
        val uri=if(tree!=null) {
            val parent=DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree))
            DocumentsContract.createDocument(resolver,parent,mime,name) ?: error("Selected folder is not writable; choose a different folder.")
        }else if(Build.VERSION.SDK_INT>=29){
            pending=true
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI,ContentValues().apply{
                put(MediaStore.Downloads.DISPLAY_NAME,name);put(MediaStore.Downloads.MIME_TYPE,mime)
                put(MediaStore.Downloads.RELATIVE_PATH,Environment.DIRECTORY_DOWNLOADS+"/MotionSalt")
                put(MediaStore.Downloads.IS_PENDING,1)
            }) ?: error("Could not create a file in Downloads")
        }else error("Choose a download folder on Android 8 or 9.")
        try {
            val size=file.inputStream().use { input -> resolver.openOutputStream(uri,"w")?.use{input.copyTo(it)} ?: error("Could not write destination") }
            RangeResume.verify(size,file.length())
            if(pending)resolver.update(uri,ContentValues().apply{put(MediaStore.Downloads.IS_PENDING,0)},null,null)
            return uri
        } catch(e:Exception){runCatching{resolver.delete(uri,null,null)};throw e}
    }
    private fun notification(pct:Int,msg:String,uri:Uri?=null,mime:String="application/octet-stream"):Notification {
        val intent=if(uri!=null) Intent(Intent.ACTION_VIEW).setDataAndType(uri,mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            else Intent(this,MainActivity::class.java)
        return Notification.Builder(this,"msu_download").setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("MotionSalt download").setContentText(msg).setContentIntent(PendingIntent.getActivity(this,22,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setProgress(100,pct,false).setOngoing(uri==null).setAutoCancel(uri!=null).setOnlyAlertOnce(true).build()
    }
    override fun onTimeout(startId:Int,fgsType:Int){stopSelf(startId)}
    override fun onDestroy(){scope.cancel();super.onDestroy()}
    companion object {
        val states=MutableStateFlow<Map<String,DownloadState>>(emptyMap())
        fun key(pair:Pairing,id:String)="${pair.id}:$id"
        private fun set(key:String,value:DownloadState){states.update{it+mapOf(key to value)}}
        fun start(ctx:Context,id:String){ContextCompat.startForegroundService(ctx,Intent(ctx,Downloads::class.java).putExtra("job",id))}
        fun saved(ctx:Context,pair:Pairing,id:String):Uri?=ctx.getSharedPreferences(DOWNLOAD_PREFS,0).getString("uri:${key(pair,id)}",null)?.let(Uri::parse)
        fun folder(ctx:Context,uri:Uri){ctx.contentResolver.takePersistableUriPermission(uri,Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION);ctx.getSharedPreferences(DOWNLOAD_PREFS,0).edit().putString("folder",uri.toString()).apply()}
    }
}
