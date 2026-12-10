package com.motionsalt.upscaler

import android.Manifest
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.motionsalt.core.MediaAccessStatus
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StorageSaveAndroidTest {
    private lateinit var ctx: Context
    private val createdUris = mutableListOf<android.net.Uri>()
    private val tempFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        ctx = InstrumentationRegistry.getInstrumentation().targetContext
    }

    @After
    fun tearDown() {
        createdUris.forEach { uri ->
            runCatching {
                if (uri.scheme == "content") ctx.contentResolver.delete(uri, null, null)
                else uri.path?.let { File(it).delete() }
            }
        }
        tempFiles.forEach { runCatching { it.delete() } }
    }

    private fun grantPermission(perm: String) {
        val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        ui.executeShellCommand("pm grant ${ctx.packageName} $perm").use { pfd ->
            pfd.fileDescriptor
            Thread.sleep(250)
        }
    }

    @Test
    fun savesVideoAndImageIntoFixedDcimMotionSaltUpscalerAndAvoidsCollisions() {
        if (Build.VERSION.SDK_INT >= 33) {
            grantPermission(Manifest.permission.READ_MEDIA_VIDEO)
            grantPermission(Manifest.permission.READ_MEDIA_IMAGES)
        } else if (Build.VERSION.SDK_INT >= 29) {
            grantPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
        } else {
            grantPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
            grantPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        assertEquals(MediaAccessStatus.Granted, Downloads.mediaAccessStatus(ctx))

        // Tiny valid-sized sample payloads written to fixed DCIM/MotionSalt Upscaler folder
        val videoTmp = File(ctx.cacheDir, "msu_test_clip.mp4").apply {
            writeBytes(ByteArray(2048) { (it and 0xff).toByte() })
        }
        val imageTmp = File(ctx.cacheDir, "msu_test_frame.png").apply {
            writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(256))
        }
        tempFiles += videoTmp
        tempFiles += imageTmp

        val uniqueBase = "msu_emu_${System.currentTimeMillis()}"
        val (videoUri1, msg1) = Downloads.saveToFixedFolder(
            ctx,
            videoTmp,
            "$uniqueBase.mp4",
            "video/mp4",
            videoTmp.length(),
        )
        createdUris += videoUri1
        assertEquals("Saved to DCIM/MotionSalt Upscaler", msg1)

        val (videoUri2, msg2) = Downloads.saveToFixedFolder(
            ctx,
            videoTmp,
            "$uniqueBase.mp4",
            "video/mp4",
            videoTmp.length(),
        )
        createdUris += videoUri2
        assertEquals("Saved to DCIM/MotionSalt Upscaler", msg2)
        assertTrue("Second save should create a separate non-colliding entry", videoUri1 != videoUri2)

        val (imageUri, msgImg) = Downloads.saveToFixedFolder(
            ctx,
            imageTmp,
            "$uniqueBase.png",
            "image/png",
            imageTmp.length(),
        )
        createdUris += imageUri
        assertEquals("Saved to DCIM/MotionSalt Upscaler", msgImg)

        if (Build.VERSION.SDK_INT >= 29) {
            ctx.contentResolver.query(
                videoUri2,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH),
                null,
                null,
                null,
            )?.use { c ->
                assertTrue("MediaStore entry for duplicate video should exist", c.moveToFirst())
                val disp = c.getString(0)
                val rel = c.getString(1)
                assertEquals("$uniqueBase (1).mp4", disp)
                assertTrue("Expected DCIM/MotionSalt Upscaler relative path, got $rel", rel.startsWith("${Environment.DIRECTORY_DCIM}/MotionSalt Upscaler"))
            } ?: error("Null cursor querying saved MediaStore video")
        } else {
            @Suppress("DEPRECATION")
            val legacyDir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), "MotionSalt Upscaler")
            val first = File(legacyDir, "$uniqueBase.mp4")
            val second = File(legacyDir, "$uniqueBase (1).mp4")
            val img = File(legacyDir, "$uniqueBase.png")
            tempFiles += listOf(first, second, img)
            assertTrue("Expected first legacy video at ${first.absolutePath}", first.exists() && first.length() == videoTmp.length())
            assertTrue("Expected non-colliding legacy video at ${second.absolutePath}", second.exists() && second.length() == videoTmp.length())
            assertTrue("Expected legacy image at ${img.absolutePath}", img.exists() && img.length() == imageTmp.length())
            assertNotNull(videoUri1)
        }
    }
}
