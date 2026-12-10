package com.motionsalt.upscaler.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.motionsalt.core.DEFAULT_SAVE_FOLDER_NAME
import com.motionsalt.core.MAX_PRESET_BYTES
import com.motionsalt.core.PRESET_MIME_TYPE
import com.motionsalt.core.PresetCodec
import java.io.ByteArrayOutputStream
import java.io.File

object PresetStorage {
    fun writeCacheFile(context: Context, name: String, json: String): File {
        val dir = File(context.cacheDir, "presets").apply { mkdirs() }
        val file = File(dir, PresetCodec.safeFileName(name))
        file.writeText(json, Charsets.UTF_8)
        return file
    }

    fun buildShareIntent(context: Context, name: String, json: String): Intent {
        val file = writeCacheFile(context, name, json)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = PRESET_MIME_TYPE
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, PresetCodec.sanitizeName(name))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, null).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    fun saveToDownloads(context: Context, name: String, json: String): Uri? {
        val fileName = PresetCodec.safeFileName(name)
        val bytes = json.toByteArray(Charsets.UTF_8)
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, PRESET_MIME_TYPE)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$DEFAULT_SAVE_FOLDER_NAME")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val cr = context.contentResolver
            val uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            return runCatching {
                cr.openOutputStream(uri)?.use { it.write(bytes) } ?: error("Cannot write")
                cr.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
                uri
            }.onFailure {
                runCatching { cr.delete(uri, null, null) }
            }.getOrNull()
        }
        @Suppress("DEPRECATION")
        val root = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val dir = File(root, DEFAULT_SAVE_FOLDER_NAME)
        return runCatching {
            dir.mkdirs()
            val out = File(dir, fileName)
            out.writeBytes(bytes)
            Uri.fromFile(out)
        }.getOrNull()
    }

    fun readPresetBytes(context: Context, uri: Uri): ByteArray? {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(4096)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    out.write(buf, 0, n)
                    if (total > MAX_PRESET_BYTES) break
                }
                out.toByteArray()
            }
        }.getOrNull()
    }
}
