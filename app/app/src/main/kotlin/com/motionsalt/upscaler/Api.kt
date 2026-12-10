package com.motionsalt.upscaler

import com.motionsalt.core.ColabFilesListing
import com.motionsalt.core.Pairing
import com.motionsalt.core.Source
import java.io.IOException
import java.io.InputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONObject

object Api {
    /** Raw bytes (preview frames). Errors carry the same safe messages as [call]. */
    suspend fun bytes(pair: Pairing, path: String): ByteArray = withContext(Dispatchers.IO) {
        try {
            http.newCall(request(pair, path).build()).execute().use { res ->
                if (!res.isSuccessful) throw ApiFailure("Image request failed (HTTP ${res.code}).", res.code)
                res.body?.bytes() ?: ByteArray(0)
            }
        } catch (e: IOException) {
            throw ApiFailure("Could not reach Colab. Check your internet connection and that the cell is running.", offline = true)
        }
    }

    /** Ask the rendezvous Worker for this session's current address; null when it cannot say. */
    suspend fun rendezvous(pair: Pairing): com.motionsalt.core.RvAnswer? = withContext(Dispatchers.IO) {
        val base = pair.rv ?: return@withContext null
        runCatching {
            val req = Request.Builder().url("$base/v1/s/${pair.id}").header("Authorization", "Bearer " + pair.token).build()
            http.newBuilder().callTimeout(12, TimeUnit.SECONDS).build().newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val j = JSONObject(res.body!!.string())
                val silent = ((j.getLong("server_time") - j.getLong("last_heartbeat_at")) / 1000).coerceAtLeast(0)
                com.motionsalt.core.RvAnswer(j.getString("url").trimEnd('/'), silent, j.optJSONObject("diag"))
            }
        }.getOrNull()
    }

    val http = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(12, TimeUnit.SECONDS).readTimeout(34, TimeUnit.SECONDS).build()

    private val uploadHttp by lazy {
        http.newBuilder()
            .writeTimeout(10, TimeUnit.MINUTES)
            .readTimeout(5, TimeUnit.MINUTES)
            .callTimeout(15, TimeUnit.MINUTES)
            .build()
    }

    fun request(pair: Pairing, path: String): Request.Builder = Request.Builder()
        .url(pair.url + "/api/v1" + path).header("Authorization", "Bearer " + pair.token)

    suspend fun call(pair: Pairing, path: String, method: String = "GET", data: JSONObject? = null): JSONObject = withContext(Dispatchers.IO) {
        val req = request(pair, path).apply {
            if (method == "POST") post((data ?: JSONObject()).toString().toRequestBody("application/json".toMediaType()))
            if (method == "DELETE") delete()
        }.build()
        try {
            http.newCall(req).execute().use { res ->
                val body = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    val fallback = when (res.code) {
                        401 -> "Pairing code rejected. Copy a new code from Colab."
                        403, 404, 502, 503, 504, 530 -> "Colab session unavailable. Rerun the notebook cell and reconnect."
                        else -> "Server request failed (HTTP ${res.code})."
                    }
                    throw ApiFailure(runCatching { JSONObject(body).getJSONObject("error").getString("message") }.getOrDefault(fallback), res.code, tooLarge = res.code == 413)
                }
                if (body.isBlank()) JSONObject() else JSONObject(body)
            }
        } catch (e: IOException) {
            throw ApiFailure("Could not reach Colab. Check your internet connection and that the cell is running.", offline = true)
        }
    }

    suspend fun uploadSource(
        pair: Pairing,
        filename: String,
        sizeBytes: Long?,
        contentType: String?,
        openStream: () -> InputStream,
        onProgress: (sent: Long, total: Long?) -> Unit,
    ): Source = withContext(Dispatchers.IO) {
        val encoded = URLEncoder.encode(filename, "UTF-8").replace("+", "%20")
        val media = (contentType ?: "application/octet-stream").toMediaTypeOrNull() ?: "application/octet-stream".toMediaType()
        val body = object : RequestBody() {
            override fun contentType(): MediaType = media
            override fun contentLength(): Long = sizeBytes?.takeIf { it > 0L } ?: -1L
            override fun writeTo(sink: BufferedSink) {
                val buf = ByteArray(64 * 1024)
                var sent = 0L
                var lastReport = 0L
                openStream().use { input ->
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        sink.write(buf, 0, read)
                        sent += read
                        val now = System.currentTimeMillis()
                        if (now - lastReport >= 150L) {
                            lastReport = now
                            onProgress(sent, sizeBytes)
                        }
                    }
                }
                onProgress(sent, sizeBytes ?: sent)
            }
        }
        val req = request(pair, "/sources/upload?filename=$encoded").post(body).build()
        val call = uploadHttp.newCall(req)
        val handle = currentCoroutineContext()[kotlinx.coroutines.Job]?.invokeOnCompletion { cause ->
            if (cause != null) call.cancel()
        }
        try {
            call.execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    if (res.code == 413) {
                        val msg = runCatching { JSONObject(raw).getJSONObject("error").getString("message") }
                            .getOrDefault("This file is too big for the app upload. Open the Colab browser and upload it there.")
                        throw ApiFailure(msg, http = 413, tooLarge = true)
                    }
                    val fallback = when (res.code) {
                        401 -> "Pairing code rejected. Copy a new code from Colab."
                        403, 404, 502, 503, 504, 530 -> "Colab session unavailable. Rerun the notebook cell and reconnect."
                        507 -> "The Colab disk is nearly full."
                        else -> "Upload failed (HTTP ${res.code})."
                    }
                    throw ApiFailure(runCatching { JSONObject(raw).getJSONObject("error").getString("message") }.getOrDefault(fallback), res.code)
                }
                Source.parse(if (raw.isBlank()) JSONObject() else JSONObject(raw))
            }
        } catch (e: IOException) {
            if (call.isCanceled()) throw kotlinx.coroutines.CancellationException("Upload cancelled")
            throw ApiFailure("Could not reach Colab. Check your internet connection and that the cell is running.", offline = true)
        } finally {
            handle?.dispose()
        }
    }

    suspend fun listColabFiles(pair: Pairing): ColabFilesListing =
        ColabFilesListing.parse(call(pair, "/colab-files"))

    suspend fun addLocalSource(pair: Pairing, name: String): Source =
        Source.parse(call(pair, "/sources/local", "POST", JSONObject().put("name", name)))

    suspend fun deleteColabFile(pair: Pairing, name: String) {
        val encoded = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
        call(pair, "/colab-files?name=$encoded", "DELETE")
    }
}

/** [http] is the status code when the server answered; [offline] means the request never reached it. */
class ApiFailure(
    message: String,
    val http: Int? = null,
    val offline: Boolean = false,
    val tooLarge: Boolean = false,
) : RuntimeException(message)

/** [Backend] over the paired session, used by the shared core flows. */
class AppBackend(private val pair: Pairing) : com.motionsalt.core.Backend {
    override suspend fun json(path: String, method: String, body: JSONObject?) = Api.call(pair, path, method, body)
    override suspend fun bytes(path: String) = Api.bytes(pair, path)
}
