package com.motionsalt.upscaler

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.motionsalt.core.Pairing
import com.motionsalt.core.Protocol
import kotlinx.coroutines.*
import org.json.JSONObject

class Monitor: Service() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private var task:Job?=null
    private var logTask:Job?=null
    private var wake:PowerManager.WakeLock?=null
    private var pair:Pairing?=null
    private var current:String?=null
    private var latest="Waiting for Colab events"
    private val manager get()=getSystemService(NotificationManager::class.java)
    override fun onBind(intent:Intent?):IBinder?=null
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        manager.createNotificationChannel(NotificationChannel(CHANNEL,"Upscale progress",NotificationManager.IMPORTANCE_LOW))
        if(intent?.action==CANCEL) {
            val session=pair;val id=current
            if(session!=null&&id!=null) scope.launch {runCatching{Api.call(session,"/jobs/$id/cancel","POST")}}
            return START_NOT_STICKY
        }
        val raw=getSharedPreferences("msu_private",0).getString("last_code",null)
        val pairing=raw?.let{runCatching{Protocol.parse(it)}.getOrNull()}
        if(pairing==null){stopSelf();return START_NOT_STICKY}
        pair=pairing
        startForeground(NOTIFY,notification("Connecting to Colab",0,false))
        logTask?.cancel();task?.cancel()
        logTask=scope.launch {
            val db=SessionLogs(this@Monitor)
            try {collectSession(pairing,db){events->
                events.lastOrNull{it.kind!="heartbeat"}?.let{e->withContext(Dispatchers.Main){latest=e.message}}
            }} finally {db.close()}
        }
        task=scope.launch {
            var idle=0; var failures=0
            while(isActive) {
                try {
                    val health=Api.call(pairing,"/health")
                    failures=0
                    val setup=health.optJSONObject("setup")
                    current=health.optString("active_job").takeUnless{it.isBlank()||it=="null"}
                    val id=current
                    val job=id?.let{Api.call(pairing,"/jobs/$it")}
                    val active=id!=null || (setup?.optString("state")=="running") || health.optInt("queue_length")>0
                    val progress=job?.optJSONObject("progress")?.optInt("pct") ?: setup?.optInt("percent") ?: 0
                    val title=job?.optJSONObject("stage")?.optString("title") ?: if(active) "Colab work in progress" else "Waiting for job"
                    wakeIf(id!=null)
                    manager.notify(NOTIFY,notification(title,progress,id!=null))
                    idle=if(active)0 else idle+1
                    if(idle>=5){stopSelf();break}
                }catch(e:CancellationException){throw e}
                catch(_:Exception){wakeIf(false);manager.notify(NOTIFY,notification("Colab connection interrupted",0,false));if(++failures>=20){stopSelf();break}}
                delay(2200)
            }
        }
        return START_NOT_STICKY
    }
    private fun wakeIf(active:Boolean){
        if(active){
            val lock=wake?:getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,"motionsalt:job").apply{setReferenceCounted(false);wake=this}
            if(!lock.isHeld)lock.acquire(15*60*1000L)
        }else wake?.takeIf{it.isHeld}?.release()
    }
    private fun notification(title:String,pct:Int,cancel:Boolean):Notification {
        val open=PendingIntent.getActivity(this,0,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n=Notification.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle(title)
            .setContentText(latest.take(140)).setStyle(Notification.BigTextStyle().bigText(latest.take(340)))
            .setOnlyAlertOnce(true).setOngoing(true).setContentIntent(open).setProgress(100,pct.coerceIn(0,100),false)
        if(cancel) n.addAction(Notification.Action.Builder(null,"Cancel job",PendingIntent.getService(this,1,Intent(this,Monitor::class.java).setAction(CANCEL),PendingIntent.FLAG_IMMUTABLE)).build())
        return n.build()
    }
    override fun onTimeout(startId:Int,fgsType:Int){stopSelf(startId)}
    override fun onDestroy(){scope.cancel();wakeIf(false);stopForeground(STOP_FOREGROUND_REMOVE);super.onDestroy()}
    companion object {
        const val CHANNEL="msu_progress";const val NOTIFY=410;const val CANCEL="com.motionsalt.upscaler.CANCEL"
        fun start(context:Context){runCatching{ContextCompat.startForegroundService(context,Intent(context,Monitor::class.java))}}
    }
}

@Composable
fun BackgroundSettings(){
    val ctx=LocalContext.current
    val prefs=remember{ctx.getSharedPreferences("msu_private",0)}
    val pm=ctx.getSystemService(PowerManager::class.java)
    var exempt by remember{mutableStateOf(pm.isIgnoringBatteryOptimizations(ctx.packageName))}
    var notif by remember{mutableStateOf(Build.VERSION.SDK_INT<33||ContextCompat.checkSelfPermission(ctx,Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)}
    var first by remember{mutableStateOf(!prefs.getBoolean("permissions_explained",false))}
    val notification=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){notif=it}
    val battery=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){exempt=pm.isIgnoringBatteryOptimizations(ctx.packageName)}
    fun allowBattery(){runCatching{battery.launch(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,Uri.parse("package:${ctx.packageName}")))}
        .onFailure{battery.launch(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))}}
    if(first) AlertDialog(onDismissRequest={first=false;prefs.edit().putBoolean("permissions_explained",true).apply()},
        title={Text("Background progress")},text={Text("Notifications show setup and job progress while you use another app. Battery settings can help Android keep the connection alive. Colab keeps processing even if Android closes the app.")},
        confirmButton={TextButton(onClick={first=false;prefs.edit().putBoolean("permissions_explained",true).apply();if(Build.VERSION.SDK_INT>=33&&!notif)notification.launch(Manifest.permission.POST_NOTIFICATIONS)}){Text("Continue")}},
        dismissButton={TextButton(onClick={first=false;prefs.edit().putBoolean("permissions_explained",true).apply()}){Text("Not now")}})
    Text("Background monitoring",style=MaterialTheme.typography.titleMedium)
    if(!notif&&Build.VERSION.SDK_INT>=33){Text("Allow notifications to see job progress away from the app.");OutlinedButton(onClick={notification.launch(Manifest.permission.POST_NOTIFICATIONS)}){Text("Allow notifications")}}
    Text(if(exempt)"Battery restriction exemption enabled" else "Battery optimisation may interrupt progress alerts",color=if(exempt)MaterialTheme.colorScheme.primary else Color(0xFFB87313))
    if(!exempt){Text("Allow unrestricted background use if notifications stop when the screen is off.");OutlinedButton(onClick={allowBattery()}){Text("Allow background activity")}}
    val vendor=Build.MANUFACTURER.lowercase()
    Text(when{
        vendor.contains("samsung")->"Samsung: Battery > Background usage limits > Never auto sleeping apps."
        vendor.contains("xiaomi")->"Xiaomi: turn on Autostart and choose No restrictions under Battery saver."
        vendor.contains("tecno")||vendor.contains("infinix")->"HiOS / XOS: allow Auto-start in Phone Master and lock MotionSalt in Recents."
        vendor.contains("huawei")->"Huawei: Battery > App launch > Manage manually; allow background activity."
        vendor.contains("oppo")||vendor.contains("vivo")->"Allow Auto launch in App management and lock MotionSalt in Recents."
        else->"If your phone still closes MotionSalt, allow autostart and lock it in Recents if those options are available."
    },style=MaterialTheme.typography.bodySmall)
}
