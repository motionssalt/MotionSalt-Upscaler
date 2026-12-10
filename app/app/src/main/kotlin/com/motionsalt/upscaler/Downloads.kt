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
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.motionsalt.core.DEFAULT_SAVE_FOLDER_NAME
import com.motionsalt.core.FallbackReason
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
private const val PREF_FOLDER = "folder"
private const val PREF_FALLBACK = "folder_fallback"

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
            set(key, DownloadState(0, "Storage access is needed to save to Downloads/$DEFAULT_SAVE_FOLDER_NAME.", needsStorageFix = true))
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
        val result = publish(file, filename, mime, bytes)
        file.delete()
        prefs.edit().remove("etag:$key").apply()
        return result
    }

    private fun publish(file: File, name: String, mime: String, bytes: Long): Pair<Uri, String> {
        val extAvail = runCatching { StatFs(Environment.getExternalStorageDirectory().absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
        if (!SavePolicy.hasEnoughSpace(extAvail, bytes)) {
            error("Not enough free storage on this phone (${humanBytes(bytes)} needed, ${humanBytes(extAvail)} free).")
        }
        val readiness = currentReadiness(this)
        val plan = when (readiness) {
            is StorageReadiness.NeedsFix -> throw StoragePermissionRequiredException("Storage access is needed to save to Downloads/$DEFAULT_SAVE_FOLDER_NAME.")
            is StorageReadiness.Ready -> readiness.plan
        }
        var fallbackFromInvalidSaf = plan.fallbackReason == FallbackReason.UnwritableTree
        if (plan.target == SaveTarget.SafTree && plan.treeUri != null) {
            val safAttempt = runCatching { writeToSafTree(Uri.parse(plan.treeUri), file, name, mime) }.getOrNull()
            if (safAttempt != null) {
                prefs.edit().remove(PREF_FALLBACK).apply()
                return safAttempt to "Saved to chosen folder"
            }
            // Saved folder grant was lost/revoked/deleted: clear stale pref and fall back cleanly.
            prefs.edit().remove(PREF_FOLDER).putBoolean(PREF_FALLBACK, true).apply()
            fallbackFromInvalidSaf = true
            val fallbackPlan = SavePolicy.evaluate(Build.VERSION.SDK_INT, null, false, legacyWriteAllowed(this))
            return when (fallbackPlan) {
                is StorageReadiness.NeedsFix -> throw StoragePermissionRequiredException("Custom folder access was lost; allow storage access to save to Downloads/$DEFAULT_SAVE_FOLDER_NAME.")
                is StorageReadiness.Ready -> writeDefault(fallbackPlan.plan, file, name, mime, fallbackNotified = true)
            }
        }
        if (fallbackFromInvalidSaf) {
            prefs.edit().remove(PREF_FOLDER).putBoolean(PREF_FALLBACK, true).apply()
        }
        return writeDefault(plan, file, name, mime, fallbackFromInvalidSaf)
    }

    private fun writeDefault(plan: SavePlan, file: File, name: String, mime: String, fallbackNotified: Boolean): Pair<Uri, String> {
        val uri = when (plan.target) {
            SaveTarget.MediaStoreDownloads -> writeToMediaStore(file, name, mime)
            SaveTarget.LegacyDownloads -> writeToLegacyDownloads(file, name, mime)
            SaveTarget.SafTree -> error("Unexpected SAF target in fallback")
        }
        val msg = if (fallbackNotified) {
            "Saved to Downloads/$DEFAULT_SAVE_FOLDER_NAME (previous custom folder access was lost)"
        } else {
            "Saved to Downloads/$DEFAULT_SAVE_FOLDER_NAME"
        }
        return uri to msg
    }

    private fun writeToSafTree(tree: Uri, file: File, name: String, mime: String): Uri {
        val parentId = DocumentsContract.getTreeDocumentId(tree)
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, parentId)
        val existing = listSafChildNames(contentResolver, tree, parentId)
        val uniqueName = SavePolicy.uniqueFileName(name, existing)
        val uri = DocumentsContract.createDocument(contentResolver, parent, mime, uniqueName)
            ?: error("Could not create file in custom folder")
        try {
            val size = file.inputStream().use { input ->
                contentResolver.openOutputStream(uri, "w")?.use { input.copyTo(it) } ?: error("Could not write destination")
            }
            RangeResume.verify(size, file.length())
            return uri
        } catch (e: Exception) {
            runCatching { contentResolver.delete(uri, null, null) }
            throw e
        }
    }

    private fun writeToMediaStore(file: File, name: String, mime: String): Uri {
        val uri = contentResolver.insert(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + DEFAULT_SAVE_FOLDER_NAME)
                put(MediaStore.Downloads.IS_PENDING, 1)
            },
        ) ?: error("Could not create a file in Downloads/$DEFAULT_SAVE_FOLDER_NAME")
        try {
            val size = file.inputStream().use { input ->
                contentResolver.openOutputStream(uri, "w")?.use { input.copyTo(it) } ?: error("Could not write destination")
            }
            RangeResume.verify(size, file.length())
            contentResolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            return uri
        } catch (e: Exception) {
            runCatching { contentResolver.delete(uri, null, null) }
            throw e
        }
    }

    @Suppress("DEPRECATION")
    private fun writeToLegacyDownloads(file: File, name: String, mime: String): Uri {
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val targetDir = File(downloadsDir, DEFAULT_SAVE_FOLDER_NAME)
        if (!targetDir.exists() && !targetDir.mkdirs()) {
            error("Could not create Downloads/$DEFAULT_SAVE_FOLDER_NAME")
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
                MediaScannerConnection.scanFile(this, arrayOf(dest.absolutePath), arrayOf(mime)) { _, contentUri ->
                    scanned = contentUri
                    latch.countDown()
                }
                latch.await(2, TimeUnit.SECONDS)
            }
            return scanned ?: Uri.fromFile(dest)
        } catch (e: Exception) {
            runCatching { dest.delete() }
            throw e
        }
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

        fun savedFolderUri(ctx: Context): String? =
            ctx.getSharedPreferences(DOWNLOAD_PREFS, 0).getString(PREF_FOLDER, null)

        fun fallbackNotice(ctx: Context): Boolean =
            ctx.getSharedPreferences(DOWNLOAD_PREFS, 0).getBoolean(PREF_FALLBACK, false)

        fun clearFallbackNotice(ctx: Context) {
            ctx.getSharedPreferences(DOWNLOAD_PREFS, 0).edit().remove(PREF_FALLBACK).apply()
        }

        fun folder(ctx: Context, uri: Uri) {
            ctx.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            ctx.getSharedPreferences(DOWNLOAD_PREFS, 0).edit()
                .putString(PREF_FOLDER, uri.toString())
                .remove(PREF_FALLBACK)
                .apply()
        }

        fun clearFolder(ctx: Context) {
            val sp = ctx.getSharedPreferences(DOWNLOAD_PREFS, 0)
            val prev = sp.getString(PREF_FOLDER, null)?.let(Uri::parse)
            if (prev != null) {
                runCatching {
                    ctx.contentResolver.releasePersistableUriPermission(
                        prev,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                }
            }
            sp.edit().remove(PREF_FOLDER).remove(PREF_FALLBACK).apply()
        }

        fun legacyWriteAllowed(ctx: Context, sdkInt: Int = Build.VERSION.SDK_INT): Boolean =
            sdkInt >= 29 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

        fun isSafTreeWritable(ctx: Context, uriString: String?): Boolean {
            if (uriString.isNullOrBlank()) return false
            return runCatching {
                val uri = Uri.parse(uriString)
                val persisted = ctx.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }
                if (!persisted) return@runCatching false
                val docUri = DocumentsContract.buildDocumentUriUsingTree(uri, DocumentsContract.getTreeDocumentId(uri))
                ctx.contentResolver.query(docUri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null)?.use { c ->
                    c.moveToFirst()
                } == true
            }.getOrDefault(false)
        }

        fun currentReadiness(ctx: Context, sdkInt: Int = Build.VERSION.SDK_INT): StorageReadiness {
            val savedTree = savedFolderUri(ctx)
            val treeOk = isSafTreeWritable(ctx, savedTree)
            if (savedTree != null && !treeOk) {
                // Saved custom grant was lost/revoked: clear stale URI and flag notice for UI.
                ctx.getSharedPreferences(DOWNLOAD_PREFS, 0).edit()
                    .remove(PREF_FOLDER)
                    .putBoolean(PREF_FALLBACK, true)
                    .apply()
            }
            return SavePolicy.evaluate(sdkInt, if (treeOk) savedTree else null, treeOk, legacyWriteAllowed(ctx, sdkInt))
        }

        fun openSavedIntent(uri: Uri, mime: String?): Intent {
            return if (uri.scheme == "file") {
                Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } else {
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, mime ?: "*/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }
}

private class StoragePermissionRequiredException(message: String) : IllegalStateException(message)

private fun listSafChildNames(resolver: ContentResolver, tree: Uri, parentId: String): Set<String> {
    val out = mutableSetOf<String>()
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
    runCatching {
        resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            val idx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            if (idx >= 0) while (c.moveToNext()) {
                c.getString(idx)?.let { out += it.lowercase() }
            }
        }
    }
    return out
}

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
