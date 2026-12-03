package com.motionsalt.upscaler

import com.motionsalt.core.Pairing
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

object Api {
    val http=OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(12, TimeUnit.SECONDS).readTimeout(34, TimeUnit.SECONDS).build()
    fun request(pair: Pairing,path: String): Request.Builder = Request.Builder()
        .url(pair.url+"/api/v1"+path).header("Authorization","Bearer "+pair.token)
    suspend fun call(pair: Pairing,path: String,method: String="GET",data: JSONObject?=null): JSONObject = withContext(Dispatchers.IO) {
        val req=request(pair,path).apply {
            if (method=="POST") post((data?:JSONObject()).toString().toRequestBody("application/json".toMediaType()))
            if (method=="DELETE") delete()
        }.build()
        try {
            http.newCall(req).execute().use { res ->
                val body=res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    val fallback=when(res.code) {
                        401 -> "Pairing code rejected. Copy a new code from Colab."
                        403, 404, 502, 503, 504, 530 -> "Colab session unavailable. Rerun the notebook cell and reconnect."
                        else -> "Server request failed (HTTP ${res.code})."
                    }
                    throw ApiFailure(runCatching{JSONObject(body).getJSONObject("error").getString("message")}.getOrDefault(fallback),res.code)
                }
                if(body.isBlank()) JSONObject() else JSONObject(body)
            }
        } catch (e: IOException) {
            throw ApiFailure("Could not reach Colab. Check your internet connection and that the cell is running.",offline=true)
        }
    }
}
/** [http] is the status code when the server answered; [offline] means the request never reached it. */
class ApiFailure(message: String, val http: Int? = null, val offline: Boolean = false): RuntimeException(message)
