package com.motionsalt.upscaler

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.motionsalt.core.LogEvent
import com.motionsalt.core.Pairing
import java.io.OutputStream
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

data class LogFilter(val level:String="",val source:String="",val stage:String="",val query:String="",val beats:Boolean=false)
class SessionLogs(ctx: Context): SQLiteOpenHelper(ctx.applicationContext,"msu_logs.db",null,1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE log(session TEXT NOT NULL,seq INTEGER NOT NULL,ts REAL NOT NULL,kind TEXT NOT NULL,level TEXT NOT NULL,source TEXT NOT NULL,stage TEXT NOT NULL,message TEXT NOT NULL,PRIMARY KEY(session,seq)) WITHOUT ROWID")
    }
    override fun onUpgrade(db: SQLiteDatabase,oldVersion:Int,newVersion:Int) = Unit
    fun last(id:String): Long = readableDatabase.rawQuery("SELECT MAX(seq) FROM log WHERE session=?",arrayOf(id)).use { if(it.moveToFirst()) it.getLong(0) else 0 }
    fun put(id:String,events:List<LogEvent>) {
        val db=writableDatabase
        db.beginTransaction()
        try {
            for(e in events) db.insertWithOnConflict("log",null,ContentValues().apply {
                put("session",id);put("seq",e.seq);put("ts",e.ts);put("kind",e.kind);put("level",e.level);put("source",e.source);put("stage",e.stage);put("message",e.message)
            },SQLiteDatabase.CONFLICT_IGNORE)
            db.setTransactionSuccessful()
        } finally {db.endTransaction()}
    }
    private fun clauses(id:String,f:LogFilter): Pair<String,Array<String>> {
        val clauses=mutableListOf("session=?");val args=mutableListOf(id)
        if(!f.beats) clauses+="kind!='heartbeat'"
        for((k,v) in listOf("level" to f.level,"source" to f.source,"stage" to f.stage)) if(v.isNotBlank()) {clauses+="$k=?";args+=v}
        if(f.query.isNotBlank()){clauses+="instr(lower(message),lower(?))>0";args+=f.query}
        return clauses.joinToString(" AND ") to args.toTypedArray()
    }
    private fun row(c:Cursor)=LogEvent(c.getLong(0),c.getDouble(1),c.getString(2),c.getString(3),c.getString(4),c.getString(5),c.getString(6))
    private val columns="seq,ts,kind,level,source,stage,message"
    fun page(id:String,f:LogFilter,before:Long=Long.MAX_VALUE,limit:Int=500): List<LogEvent> {
        val (where,args)=clauses(id,f)
        return readableDatabase.rawQuery("SELECT $columns FROM log WHERE $where AND seq<? ORDER BY seq DESC LIMIT ${limit.coerceIn(1,500)}",args+before.toString()).use{ c ->
            buildList{while(c.moveToNext()) add(row(c))}.asReversed()
        }
    }
    fun write(id:String,f:LogFilter,out:OutputStream) {
        val (where,args)=clauses(id,f)
        out.bufferedWriter().use { sink ->
            readableDatabase.rawQuery("SELECT $columns FROM log WHERE $where ORDER BY seq",args).use{ c ->
                while(c.moveToNext()){ sink.write(row(c).line());sink.newLine() }
            }
        }
    }
}

suspend fun collectSession(pair:Pairing,store:SessionLogs,update:suspend (List<LogEvent>)->Unit)=withContext(Dispatchers.IO) {
    var cursor=store.last(pair.id)
    suspend fun save(events:List<LogEvent>) {
        if(events.isEmpty()) return
        store.put(pair.id,events)
        cursor=maxOf(cursor,events.maxOf{it.seq})
        update(events)
    }
    while(isActive) {
        val messages=Channel<String>(512)
        val sock=Api.http.newWebSocket(Api.request(pair,"/stream?after=$cursor").build(),object:WebSocketListener(){
            override fun onMessage(webSocket:WebSocket,text:String){ if(messages.trySend(text).isFailure) {messages.close();webSocket.cancel()} }
            override fun onClosed(webSocket:WebSocket,code:Int,reason:String){messages.close()}
            override fun onClosing(webSocket:WebSocket,code:Int,reason:String){messages.close();webSocket.close(1000,null)}
            override fun onFailure(webSocket:WebSocket,t:Throwable,response:Response?){messages.close()}
        })
        try {
            while(isActive) {
                val first=withTimeoutOrNull(28_000){messages.receiveCatching().getOrNull()} ?: break
                val batch=buildList {
                    add(first)
                    repeat(149) { add(messages.tryReceive().getOrNull() ?: return@buildList) }
                }
                save(batch.mapNotNull { runCatching{LogEvent.decode(JSONObject(it))}.getOrNull() })
            }
        } finally {messages.cancel();sock.cancel()}
        repeat(3) {
            try {
                val r=Api.call(pair,"/logs?after=$cursor&limit=500&wait=5")
                if(r.optString("session_id") == pair.id) {
                    val a=r.getJSONArray("events")
                    save((0 until a.length()).mapNotNull{LogEvent.decode(a.getJSONObject(it))})
                }
            } catch(e:CancellationException) {throw e}
            catch(_:Exception) {delay(1500)}
        }
    }
}
