package com.motionsalt.core

object RangeResume {
    private val contentRange=Regex("bytes (\\d+)-(\\d+)/(\\d+)")
    fun append(status:Int,offset:Long,total:Long,range:String?):Boolean {
        if(status==200) return false
        require(status==206 && offset>0) {"Unexpected download response"}
        val m=range?.let{contentRange.matchEntire(it)} ?: error("Missing Content-Range")
        require(m.groupValues[1].toLong()==offset && m.groupValues[2].toLong()==total-1 && m.groupValues[3].toLong()==total) {"Download changed on Colab"}
        return true
    }
    fun verify(actual:Long,expected:Long){require(actual==expected&&expected>0){"Download is incomplete; tap Resume download"}}
}
