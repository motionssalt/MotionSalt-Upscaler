package com.motionsalt.upscaler

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.StatFs
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.motionsalt.core.DEFAULT_SAVE_FOLDER_NAME
import com.motionsalt.core.FIXED_SAVE_DISPLAY_PATH
import com.motionsalt.core.MediaAccessStatus
import com.motionsalt.core.NotifChannel
import com.motionsalt.core.Pairing
import com.motionsalt.core.Protocol
import com.motionsalt.core.RangeResume
import com.motionsalt.core.SavePlan
import com.motionsalt.core.SavePolicy
import com.motionsalt.core.SaveTarget
import com.motionsalt.core.StorageReadiness
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

private const val DOWNLOAD_PREFS = "msu_downloads"
private const val PREF_LEGACY_FOLDER = "folder"
private const val PREF_LEGACY_FALLBACK = "folder_fallback"

data class DownloadState(
    val progress: Int,
    val message: String,
    val uri: Uri? = null,
    val running: Boolean = false,
    val needsStorageFix: Boolean = false,
)

class Downloads : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs get() = getSharedPreferences(DOWNLOAD_PREFS, 0)
    private val manager get() = getSystemService(NotificationManager::class.java)
    private var task: Job? = null
    private var runningKey: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        manager.createNotificationChannel(NotificationChannel("msu_download", "Result downloads", NotificationManager.IMPORTANCE_LOW))
        SessionService.ensureChannels(this)
        val id = intent?.getStringExtra("job") ?: prefs.getString("pending_job", null)
        val raw = getSharedPreferences("msu_private", 0).getString("last_code", null)
        val pair = raw?.let { runCatching { Protocol.parse(it) }.getOrNull() }
        if (pair == null || id == null || !id.matches(Regex("[0-9a-f]{16}"))) {
            stopSelf()
            return START_NOT_STICKY
        }
        val key = "${pair.id}:$id"
        if (task?.isActive == true) {
            if (runningKey != key) set(key, DownloadState(0, "Another download is running. Try again after it finishes."))
            return START_REDELIVER_INTENT
        }
        if (currentReadiness(this) is StorageReadiness.NeedsFix) {
            set(key, DownloadState(0, "Storage access is needed to save to $FIXED_SAVE_DISPLAY_PATH.", needsStorageFix = true))
            stopSelf()
            return START_NOT_STICKY
        }
        runningKey = key
        startForeground(421, progressNotification(0, "Preparing download"))
        prefs.edit().putString("pending_job", id).apply()
        task = scope.launch {
            try {
                // The address can change mid-download: re-read the saved session and resume with Range.
                var attempt = 0
                var done: Triple<JSONObject, Uri, String>? = null
                while (done == null) {
                    val current = getSharedPreferences("msu_private", 0).getString("last_code", null)
                        ?.let { runCatching { Protocol.parse(it) }.getOrNull() }?.takeIf { it.id == pair.id } ?: pair
                    try {
                        val info = Api.call(current, "/jobs/$id").getJSONObject("output")
                        val (uri, note) = withContext(Dispatchers.IO) { download(current, id, key, info) }
                        done = Triple(info, uri, note)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: StoragePermissionRequiredException) {
                        throw e
                    } catch (e: Exception) {
                        val transient = e is java.io.IOException || (e is ApiFailure && (e.offline || e.http in listOf(502, 503, 504, 530)))
                        if (!transient || ++attempt >= 30) throw e
                        set(key, DownloadState(0, "Reconnecting…", running = true))
                        delay(10_000)
                    }
                }
                val (output, uri, savedMsg) = done
                val filename = output.optString("filename", "MotionSalt-result").substringAfterLast('/').take(180)
                prefs.edit().remove("pending_job").putString("uri:$key", uri.toString()).putString("msg:$key", savedMsg).apply()
                set(key, DownloadState(100, savedMsg, uri))
                manager.notify(422, completeNotification(filename, savedMsg, uri, output.optString("mime", "application/octet-stream")))
            } catch (e: CancellationException) {
                throw e
            } catch (e: StoragePermissionRequiredException) {
                set(key, DownloadState(0, e.message ?: "Storage permission needed.", needsStorageFix = true))
            } catch (e: Exception) {
                set(key, DownloadState(0, e.message.orEmpty().take(240).ifBlank { "Download interrupted. Tap Resume download." }))
            } finally {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_REDELIVER_INTENT
    }

    private suspend fun download(pair: Pairing, id: String, key: String, out: JSONObject): Pair<Uri, String> {
        val bytes = out.getLong("size_bytes")
        val file = File(filesDir, "msu-${pair.id}-$id.part")
        val filename = out.optString("filename", "MotionSalt-result").substringAfterLast('/').ifBlank { "MotionSalt-result" }.take(180)
        val mime = out.optString("mime", "application/octet-stream")
        val expectedSha = out.optString("sha256", "").takeIf { it.isNotBlank() }
        val internalAvail = runCatching { StatFs(filesDir.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
        if (!SavePolicy.hasEnoughSpace(internalAvail, bytes)) {
            error("Not enough free storage on this phone (${humanBytes(bytes)} needed, ${humanBytes(internalAvail)} free).")
        }
        if (file.length() > bytes) file.delete()
        val offset = file.length()
        if (offset != bytes) {
            val req = Api.request(pair, "/jobs/$id/output").header("Accept-Encoding", "identity")
            if (offset > 0) {
                req.header("Range", "bytes=$offset-")
                prefs.getString("etag:$key", null)?.let { req.header("If-Range", it) }
            }
            Api.http.newCall(req.build()).execute().use { res ->
                if (res.code != 200 && res.code != 206) {
                    throw IllegalStateException("Download unavailable (HTTP ${res.code}); keep the Colab cell running.")
                }
                val append = RangeResume.append(res.code, offset, bytes, res.header("Content-Range"))
                prefs.edit().putString("etag:$key", res.header("ETag")).apply()
                val body = res.body ?: error("Empty output")
                body.byteStream().use { input ->
                    java.io.FileOutputStream(file, append).use { sink ->
                        val buffer = ByteArray(128 * 1024)
                        var written = if (append) offset else 0L
                        var last = -1
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            written += n
                            require(written <= bytes) { "Server output exceeded expected size" }
                            sink.write(buffer, 0, n)
                            val percent = if (bytes > 0) (written * 100 / bytes).toInt() else 100
                            if (percent != last) {
                                last = percent
                                set(key, DownloadState(percent, "Downloading · $percent%", running = true))
                                manager.notify(421, progressNotification(percent, "Downloading result"))
                            }
                        }
                    }
                }
            }
        }
        RangeResume.verify(file.length(), bytes)
        if (expectedSha != null) {
            val actualSha = fileSha256(file)
            if (!actualSha.equals(expectedSha.trim(), ignoreCase = true)) {
                file.delete()
                error("Downloaded file verification failed. Tap Resume download to try again.")
            }
        }
        set(key, DownloadState(100, "Saving result", running = true))
        val result = saveToFixedFolder(this, file, filename, mime, bytes)
        file.delete()
        prefs.edit().remove("etag:$key").apply()
        return result
    }

    private fun progressNotification(pct: Int, msg: String): Notification {
        val intent = Intent(this, MainActivity::class.java)
        return Notification.Builder(this, "msu_download")
            .setSmallIcon(R.drawable.ic_stat_brand)
            .setContentTitle("MotionSalt download")
            .setContentText(msg)
            .setContentIntent(PendingIntent.getActivity(this, 22, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setProgress(100, pct, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun completeNotification(filename: String, savedMsg: String, uri: Uri, mime: String): Notification {
        val intent = openSavedIntent(uri, mime)
        return Notification.Builder(this, NotifChannel.Alert.id)
            .setSmallIcon(R.drawable.ic_stat_brand)
            .setContentTitle("Download saved")
            .setContentText("$filename · $savedMsg")
            .setStyle(Notification.BigTextStyle().bigText("$filename · $savedMsg"))
            .setContentIntent(PendingIntent.getActivity(this, ("dl_done:" + uri).hashCode(), intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_STATUS)
            .build()
    }

    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf(startId) }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        val states = MutableStateFlow<Map<String, DownloadState>>(emptyMap())

        fun key(pair: Pairing, id: String) = "${pair.id}:$id"
        private fun set(key: String, value: DownloadState) { states.update { it + mapOf(key to value) } }

        fun start(ctx: Context, id: String) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, Downloads::class.java).putExtra("job", id))
        }

        fun saved(ctx: Context, pair: Pairing, id: String): Uri? =
            ctx.getSharedPreferences(DOWNLOAD_PREFS, 0).getString("uri:${key(pair, id)}", null)?.let(Uri::parse)

        fun savedMessage(ctx: Context, pair: Pairing, id: String): String? =
            ctx.getSharedPreferences(DOWNLOAD_PREFS, 0).getString("msg:${key(pair, id)}", null)

        fun legacyWriteAllowed(ctx: Context, sdkInt: Int = Build.VERSION.SDK_INT): Boolean {
            return sdkInt >= 29 ||
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }

        fun mediaAccessStatus(ctx: Context, sdkInt: Int = Build.VERSION.SDK_INT): MediaAccessStatus {
            val readVideo = sdkInt < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
            val readImages = sdkInt < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
            val userSelected = sdkInt >= 34 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
            val readExternal = sdkInt >= 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            val writeExternal = sdkInt >= 29 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            return SavePolicy.evaluateMediaAccess(
                sdkInt = sdkInt,
                readMediaVideo = readVideo,
                readMediaImages = readImages,
                visualUserSelected = userSelected,
                readExternal = readExternal,
                writeExternal = writeExternal,
            )
        }

        fun currentReadiness(
            ctx: Context,
            sdkInt: Int = Build.VERSION.SDK_INT,
            mime: String = "video/mp4",
            filename: String = "output.mp4",
        ): StorageReadiness {
            // Clear any legacy custom-folder prefs from older releases; save location is always fixed.
            val prefs = ctx.getSharedPreferences(DOWNLOAD_PREFS, 0)
            if (prefs.contains(PREF_LEGACY_FOLDER) || prefs.contains(PREF_LEGACY_FALLBACK)) {
                prefs.edit().remove(PREF_LEGACY_FOLDER).remove(PREF_LEGACY_FALLBACK).apply()
            }
            return SavePolicy.evaluateWrite(
                sdkInt = sdkInt,
                legacyWriteGranted = legacyWriteAllowed(ctx, sdkInt),
                mime = mime,
                filename = filename,
            )
        }

        fun saveToFixedFolder(
            ctx: Context,
            sourceFile: File,
            name: String,
            mime: String,
            bytes: Long = sourceFile.length(),
            sdkInt: Int = Build.VERSION.SDK_INT,
        ): Pair<Uri, String> {
            val extAvail = runCatching { StatFs(Environment.getExternalStorageDirectory().absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
            if (!SavePolicy.hasEnoughSpace(extAvail, bytes)) {
                error("Not enough free storage on this phone (${humanBytes(bytes)} needed, ${humanBytes(extAvail)} free).")
            }
            val readiness = currentReadiness(ctx, sdkInt = sdkInt, mime = mime, filename = name)
            val plan = when (readiness) {
                is StorageReadiness.NeedsFix -> throw StoragePermissionRequiredException("Storage access is needed to save to $FIXED_SAVE_DISPLAY_PATH.")
                is StorageReadiness.Ready -> readiness.plan
            }
            val uri = when (plan.target) {
                SaveTarget.MediaStoreMedia -> writeToMediaStoreMedia(ctx, sourceFile, name, mime)
                SaveTarget.MediaStoreDownloads -> writeToMediaStoreDownloads(ctx, sourceFile, name, mime)
                SaveTarget.LegacyMedia -> writeToLegacyMedia(ctx, sourceFile, name, mime)
            }
            return uri to "Saved to ${plan.displayPath}"
        }

        private fun writeToMediaStoreMedia(ctx: Context, file: File, name: String, mime: String): Uri {
            val isVideo = SavePolicy.isVideoOutput(mime, name)
            val collection = if (isVideo) {
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            } else {
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            }
            val relativePath = Environment.DIRECTORY_DCIM + "/" + DEFAULT_SAVE_FOLDER_NAME
            val existing = queryExistingMediaNames(ctx, collection, relativePath)
            val uniqueName = SavePolicy.uniqueFileName(name, existing)
            val resolvedMime = when {
                mime.startsWith("video/") || mime.startsWith("image/") -> mime
                isVideo -> "video/mp4"
                else -> "image/png"
            }
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, uniqueName)
                put(MediaStore.MediaColumns.MIME_TYPE, resolvedMime)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(collection, values)
                ?: error("Could not create file in $FIXED_SAVE_DISPLAY_PATH")
            try {
                val size = file.inputStream().use { input ->
                    ctx.contentResolver.openOutputStream(uri, "w")?.use { input.copyTo(it) }
                        ?: error("Could not write destination")
                }
                RangeResume.verify(size, file.length())
                ctx.contentResolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                    null,
                    null,
                )
                return uri
            } catch (e: Exception) {
                runCatching { ctx.contentResolver.delete(uri, null, null) }
                throw e
            }
        }

        private fun writeToMediaStoreDownloads(ctx: Context, file: File, name: String, mime: String): Uri {
            val relativePath = Environment.DIRECTORY_DOWNLOADS + "/" + DEFAULT_SAVE_FOLDER_NAME
            val existing = queryExistingMediaNames(ctx, MediaStore.Downloads.EXTERNAL_CONTENT_URI, relativePath)
            val uniqueName = SavePolicy.uniqueFileName(name, existing)
            val uri = ctx.contentResolver.insert(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, uniqueName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                },
            ) ?: error("Could not create a file in Download/$DEFAULT_SAVE_FOLDER_NAME")
            try {
                val size = file.inputStream().use { input ->
                    ctx.contentResolver.openOutputStream(uri, "w")?.use { input.copyTo(it) }
                        ?: error("Could not write destination")
                }
                RangeResume.verify(size, file.length())
                ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                return uri
            } catch (e: Exception) {
                runCatching { ctx.contentResolver.delete(uri, null, null) }
                throw e
            }
        }

        private fun queryExistingMediaNames(ctx: Context, collection: Uri, relativePath: String): Set<String> {
            val out = mutableSetOf<String>()
            runCatching {
                val proj = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)
                val sel = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?"
                val args = arrayOf("$relativePath%")
                ctx.contentResolver.query(collection, proj, sel, args, null)?.use { c ->
                    val idx = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        while (c.moveToNext()) {
                            c.getString(idx)?.let { out += it.lowercase() }
                        }
                    }
                }
            }
            return out
        }

        @Suppress("DEPRECATION")
        private fun writeToLegacyMedia(ctx: Context, file: File, name: String, mime: String): Uri {
            val dcimDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM)
            val targetDir = File(dcimDir, DEFAULT_SAVE_FOLDER_NAME)
            if (!targetDir.exists() && !targetDir.mkdirs()) {
                error("Could not create $FIXED_SAVE_DISPLAY_PATH")
            }
            val existing = targetDir.list()?.map { it.lowercase() }?.toSet().orEmpty()
            val uniqueName = SavePolicy.uniqueFileName(name, existing)
            val dest = File(targetDir, uniqueName)
            try {
                file.inputStream().use { input ->
                    dest.outputStream().use { output -> input.copyTo(output) }
                }
                RangeResume.verify(dest.length(), file.length())
                var scanned: Uri? = null
                val latch = CountDownLatch(1)
                runCatching {
                    MediaScannerConnection.scanFile(ctx, arrayOf(dest.absolutePath), arrayOf(mime)) { _, contentUri ->
                        scanned = contentUri
                        latch.countDown()
                    }
                    latch.await(3, TimeUnit.SECONDS)
                }
                return scanned ?: Uri.fromFile(dest)
            } catch (e: Exception) {
                runCatching { dest.delete() }
                throw e
            }
        }

        fun openSavedIntent(uri: Uri, mime: String?): Intent {
            return if (uri.scheme == "file") {
                val mediaUri = when {
                    mime?.startsWith("image/") == true -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    mime?.startsWith("video/") == true -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    else -> null
                }
                if (mediaUri != null) {
                    Intent(Intent.ACTION_VIEW, mediaUri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                } else {
                    Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            } else {
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, mime ?: "*/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }
}

private class StoragePermissionRequiredException(message: String) : IllegalStateException(message)

private fun fileSha256(file: File): String {
    val md = MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(1024 * 1024)
    file.inputStream().use { input ->
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            md.update(buf, 0, n)
        }
    }
    return md.digest().joinToString("") { "%02x".format(it) }
}

private fun humanBytes(b: Long): String {
    val mb = b / (1024.0 * 1024.0)
    return if (mb >= 1024.0) "%.1f GB".format(mb / 1024.0) else "%.0f MB".format(mb)
}
