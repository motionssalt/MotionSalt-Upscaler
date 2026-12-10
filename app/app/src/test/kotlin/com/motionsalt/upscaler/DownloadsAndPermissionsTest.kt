package com.motionsalt.upscaler

import android.Manifest
import android.app.Application
import android.app.DownloadManager
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.motionsalt.core.Job
import com.motionsalt.core.MediaAccessStatus
import com.motionsalt.core.SaveTarget
import com.motionsalt.core.StorageReadiness
import com.motionsalt.upscaler.ui.AppViewModel
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.MsuApp
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.ui.DownloadCard
import com.motionsalt.upscaler.ui.SettingsScreen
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
    fun api35MediaAccessReportsRealGrantedLimitedDeniedWithoutFakingGranted() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val appShadow = Shadows.shadowOf(ctx)
        appShadow.denyPermissions(
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        assertEquals(MediaAccessStatus.Denied, Downloads.mediaAccessStatus(ctx, sdkInt = 35))

        // Write readiness on API 35 works via MediaStore without MANAGE_EXTERNAL_STORAGE
        val writeReady = Downloads.currentReadiness(ctx, sdkInt = 35)
        assertTrue(writeReady is StorageReadiness.Ready)
        assertEquals(SaveTarget.MediaStoreMedia, (writeReady as StorageReadiness.Ready).plan.target)
        assertEquals("DCIM/MotionSalt Upscaler", writeReady.plan.displayPath)

        // Limited visual access
        appShadow.grantPermissions(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        assertEquals(MediaAccessStatus.Limited, Downloads.mediaAccessStatus(ctx, sdkInt = 35))

        // Full photos & videos access
        appShadow.grantPermissions(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_IMAGES)
        assertEquals(MediaAccessStatus.Granted, Downloads.mediaAccessStatus(ctx, sdkInt = 35))

        // Verify MANAGE_EXTERNAL_STORAGE is NOT declared in manifest
        val pkgInfo = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS)
        val requested = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertFalse(requested.contains("android.permission.MANAGE_EXTERNAL_STORAGE"))
        assertTrue(requested.contains(Manifest.permission.READ_MEDIA_VIDEO))
        assertTrue(requested.contains(Manifest.permission.READ_MEDIA_IMAGES))
        assertTrue(requested.contains(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))
        // Note: READ_EXTERNAL_STORAGE (maxSdk 32) & WRITE_EXTERNAL_STORAGE (maxSdk 28) are verified on SDK 28.
    }

    @Test
    @Config(sdk = [28], application = Application::class)
    fun api28RequiresWritePermissionAndTransitionsToReadyWhenGranted() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val appShadow = Shadows.shadowOf(ctx)
        appShadow.denyPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE)
        assertFalse(Downloads.legacyWriteAllowed(ctx, sdkInt = 28))
        assertEquals(MediaAccessStatus.Denied, Downloads.mediaAccessStatus(ctx, sdkInt = 28))
        assertTrue(Downloads.currentReadiness(ctx, sdkInt = 28) is StorageReadiness.NeedsFix)

        appShadow.grantPermissions(Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE)
        assertTrue(Downloads.legacyWriteAllowed(ctx, sdkInt = 28))
        assertEquals(MediaAccessStatus.Granted, Downloads.mediaAccessStatus(ctx, sdkInt = 28))
        val ready = Downloads.currentReadiness(ctx, sdkInt = 28)
        assertTrue(ready is StorageReadiness.Ready)
        assertEquals(SaveTarget.LegacyMedia, (ready as StorageReadiness.Ready).plan.target)
        assertEquals("DCIM/MotionSalt Upscaler", ready.plan.displayPath)
        val pkgInfo = ctx.packageManager.getPackageInfo(ctx.packageName, PackageManager.GET_PERMISSIONS)
        val requested = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertFalse(requested.contains("android.permission.MANAGE_EXTERNAL_STORAGE"))
        assertTrue(requested.contains(Manifest.permission.READ_EXTERNAL_STORAGE))
        assertTrue(requested.contains(Manifest.permission.WRITE_EXTERNAL_STORAGE))
    }

    @Test
    @Config(sdk = [35], application = Application::class)
    fun openSavedIntentAvoidsFileUriExposureAndUsesViewForContentUri() {
        val contentIntent = Downloads.openSavedIntent(Uri.parse("content://media/external/video/media/42"), "video/mp4")
        assertEquals(android.content.Intent.ACTION_VIEW, contentIntent.action)
        val fileVideoIntent = Downloads.openSavedIntent(Uri.parse("file:///storage/emulated/0/DCIM/MotionSalt%20Upscaler/out.mp4"), "video/mp4")
        assertEquals(android.content.Intent.ACTION_VIEW, fileVideoIntent.action)
        assertEquals(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, fileVideoIntent.data)
        val fileOtherIntent = Downloads.openSavedIntent(Uri.parse("file:///storage/emulated/0/Download/out.bin"), "application/octet-stream")
        assertEquals(DownloadManager.ACTION_VIEW_DOWNLOADS, fileOtherIntent.action)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = MsuApp::class)
    fun settingsShowsRealDeniedStateNeverGrantedAndFixedFolderWithoutPicker() {
        val ctx = ApplicationProvider.getApplicationContext<MsuApp>()
        SessionRepository.init(ctx)
        val appShadow = Shadows.shadowOf(ctx)
        appShadow.denyPermissions(
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        compose.setContent {
            MsTheme(ThemeChoice.Dark) {
                SettingsScreen(
                    AppViewModel(ctx, SavedStateHandle()),
                    SessionState(phase = Phase.Connected, reachable = true),
                    onSelfTest = {},
                    onDisconnect = {},
                )
            }
        }
        compose.onNodeWithText(ctx.getString(R.string.perm_media_photos_videos)).assertIsDisplayed()
        compose.onNodeWithText(ctx.getString(R.string.set_save_folder_default)).assertExists()
        // Folder picker is gone
        compose.onNodeWithText("Change save folder").assertDoesNotExist()
        // Needed status + Fix button shown rather than Allowed
        compose.onNodeWithText(ctx.getString(R.string.fix)).assertIsDisplayed()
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
