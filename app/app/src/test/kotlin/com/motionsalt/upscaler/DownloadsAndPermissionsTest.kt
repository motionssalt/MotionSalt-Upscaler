package com.motionsalt.upscaler

import android.Manifest
import android.app.Application
import android.app.DownloadManager
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.motionsalt.core.FallbackReason
import com.motionsalt.core.Job
import com.motionsalt.core.SaveTarget
import com.motionsalt.core.StorageReadiness
import com.motionsalt.upscaler.ui.DownloadCard
import com.motionsalt.upscaler.ui.theme.MsTheme
import com.motionsalt.upscaler.ui.theme.ThemeChoice
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DownloadsAndPermissionsTest {
    @get:Rule val compose = createComposeRule()

    @Test
    @Config(sdk = [35], application = Application::class)
    fun api35StorageReadyByDefaultAndInvalidSafFallsBackToMediaStore() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        ctx.getSharedPreferences("msu_downloads", 0).edit().clear().commit()

        val defaultReady = Downloads.currentReadiness(ctx, sdkInt = 35)
        assertTrue(defaultReady is StorageReadiness.Ready)
        assertEquals(SaveTarget.MediaStoreDownloads, (defaultReady as StorageReadiness.Ready).plan.target)
        assertEquals(FallbackReason.None, defaultReady.plan.fallbackReason)

        // Simulate a stale/revoked SAF URI persisted earlier
        ctx.getSharedPreferences("msu_downloads", 0).edit()
            .putString("folder", "content://com.android.externalstorage.documents/tree/primary%3ALostFolder")
            .commit()
        val fallback = Downloads.currentReadiness(ctx, sdkInt = 35)
        assertTrue(fallback is StorageReadiness.Ready)
        val plan = (fallback as StorageReadiness.Ready).plan
        assertEquals(SaveTarget.MediaStoreDownloads, plan.target)
        assertTrue(Downloads.fallbackNotice(ctx))
        assertNull(Downloads.savedFolderUri(ctx))
    }

    @Test
    @Config(sdk = [28], application = Application::class)
    fun api28RequiresWritePermissionAndTransitionsToReadyWhenGranted() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        ctx.getSharedPreferences("msu_downloads", 0).edit().clear().commit()
        val appShadow = Shadows.shadowOf(ctx)

        appShadow.denyPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        assertFalse(Downloads.legacyWriteAllowed(ctx, sdkInt = 28))
        assertTrue(Downloads.currentReadiness(ctx, sdkInt = 28) is StorageReadiness.NeedsFix)

        appShadow.grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        assertTrue(Downloads.legacyWriteAllowed(ctx, sdkInt = 28))
        val ready = Downloads.currentReadiness(ctx, sdkInt = 28)
        assertTrue(ready is StorageReadiness.Ready)
        assertEquals(SaveTarget.LegacyDownloads, (ready as StorageReadiness.Ready).plan.target)
    }

    @Test
    @Config(sdk = [35], application = Application::class)
    fun openSavedIntentAvoidsFileUriExposureAndUsesViewForContentUri() {
        val contentIntent = Downloads.openSavedIntent(Uri.parse("content://media/external/downloads/42"), "video/mp4")
        assertEquals(android.content.Intent.ACTION_VIEW, contentIntent.action)

        val fileIntent = Downloads.openSavedIntent(Uri.parse("file:///storage/emulated/0/Download/MotionSalt%20Upscaler/out.mp4"), "video/mp4")
        assertEquals(DownloadManager.ACTION_VIEW_DOWNLOADS, fileIntent.action)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = Application::class)
    fun downloadCardShowsFixCtaWhenStorageDeniedAndTriggersCallback() {
        val job = Job.parse(JSONObject("""{"id":"0123456789abcdef","source_id":"s1","state":"completed","output":{"filename":"clip-4k.mp4","size_bytes":1000000,"kind":"video","mime":"video/mp4"}}"""))
        var fixed = false
        compose.setContent {
            MsTheme(ThemeChoice.Dark) {
                DownloadCard(
                    job = job,
                    dlState = null,
                    savedUri = null,
                    savedMsg = null,
                    storageReady = false,
                    onFixStorage = { fixed = true },
                    onDownload = {},
                    onOpen = {},
                )
            }
        }
        compose.onNodeWithTag("download").assertIsNotEnabled()
        compose.onNodeWithTag("fix_storage").assertIsDisplayed().performClick()
        assertTrue(fixed)
    }
}
