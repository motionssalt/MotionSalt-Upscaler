package com.motionsalt.core

import org.json.JSONObject

data class LogEvent(val seq: Long, val ts: Double, val kind: String, val level: String, val source: String, val stage: String, val message: String) {
    fun line(): String = "$seq\t$ts\t$level\t$source\t$stage\t$message"
    companion object {
        fun decode(r: JSONObject): LogEvent? {
            val seq=r.optLong("seq",0)
            if(seq<=0) return null
            return LogEvent(seq,r.optDouble("ts",0.0),r.optString("kind","log"),r.optString("level","info"),
                r.optString("source","system"),r.optString("stage"),r.optString("message"))
        }
    }
}
