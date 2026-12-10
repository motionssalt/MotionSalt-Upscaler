package com.motionsalt.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SavePolicyTest {
    @Test fun android10PlusSavesMediaToFixedDcimFolderAndNonMediaToDownloads() {
        for (sdk in listOf(29, 30, 33, 34, 35, 37)) {
            val videoRes = SavePolicy.evaluateWrite(sdkInt = sdk, legacyWriteGranted = false, mime = "video/mp4", filename = "out.mp4")
            val videoPlan = (videoRes as StorageReadiness.Ready).plan
            assertEquals(SaveTarget.MediaStoreMedia, videoPlan.target)
            assertEquals("MotionSalt Upscaler", videoPlan.folderName)
            assertEquals("DCIM/MotionSalt Upscaler", videoPlan.displayPath)

            val imageRes = SavePolicy.evaluateWrite(sdkInt = sdk, legacyWriteGranted = false, mime = "image/png", filename = "out.png")
            val imagePlan = (imageRes as StorageReadiness.Ready).plan
            assertEquals(SaveTarget.MediaStoreMedia, imagePlan.target)
            assertEquals("DCIM/MotionSalt Upscaler", imagePlan.displayPath)

            val otherRes = SavePolicy.evaluateWrite(sdkInt = sdk, legacyWriteGranted = false, mime = "application/json", filename = "meta.json")
            val otherPlan = (otherRes as StorageReadiness.Ready).plan
            assertEquals(SaveTarget.MediaStoreDownloads, otherPlan.target)
            assertEquals("Download/MotionSalt Upscaler", otherPlan.displayPath)
        }
    }

    @Test fun android9AndBelowRequireWritePermissionForLegacyDcimFolder() {
        for (sdk in listOf(26, 27, 28)) {
            val blocked = SavePolicy.evaluateWrite(sdkInt = sdk, legacyWriteGranted = false, mime = "video/mp4", filename = "out.mp4")
            assertEquals(StorageReadiness.NeedsFix(StorageFixReason.RequestLegacyWritePermission), blocked)

            val granted = SavePolicy.evaluateWrite(sdkInt = sdk, legacyWriteGranted = true, mime = "video/mp4", filename = "out.mp4")
            val plan = (granted as StorageReadiness.Ready).plan
            assertEquals(SaveTarget.LegacyMedia, plan.target)
            assertEquals("MotionSalt Upscaler", plan.folderName)
            assertEquals("DCIM/MotionSalt Upscaler", plan.displayPath)
        }
    }

    @Test fun mediaAccessStatusMatchesRealAndroidPermissionsAcrossAllApiLevels() {
        // API 34+: full photos+videos -> Granted; visual user selected -> Limited; neither -> Denied
        assertEquals(
            MediaAccessStatus.Granted,
            SavePolicy.evaluateMediaAccess(35, readMediaVideo = true, readMediaImages = true, visualUserSelected = false, readExternal = false, writeExternal = false),
        )
        assertEquals(
            MediaAccessStatus.Limited,
            SavePolicy.evaluateMediaAccess(35, readMediaVideo = false, readMediaImages = false, visualUserSelected = true, readExternal = false, writeExternal = false),
        )
        assertEquals(
            MediaAccessStatus.Limited,
            SavePolicy.evaluateMediaAccess(34, readMediaVideo = true, readMediaImages = false, visualUserSelected = true, readExternal = false, writeExternal = false),
        )
        assertEquals(
            MediaAccessStatus.Denied,
            SavePolicy.evaluateMediaAccess(35, readMediaVideo = false, readMediaImages = false, visualUserSelected = false, readExternal = false, writeExternal = false),
        )

        // API 33: READ_MEDIA_VIDEO + READ_MEDIA_IMAGES
        assertEquals(
            MediaAccessStatus.Granted,
            SavePolicy.evaluateMediaAccess(33, readMediaVideo = true, readMediaImages = true, visualUserSelected = false, readExternal = false, writeExternal = false),
        )
        assertEquals(
            MediaAccessStatus.Denied,
            SavePolicy.evaluateMediaAccess(33, readMediaVideo = true, readMediaImages = false, visualUserSelected = false, readExternal = false, writeExternal = false),
        )

        // API 29-32: READ_EXTERNAL_STORAGE
        assertEquals(
            MediaAccessStatus.Granted,
            SavePolicy.evaluateMediaAccess(30, readMediaVideo = false, readMediaImages = false, visualUserSelected = false, readExternal = true, writeExternal = false),
        )
        assertEquals(
            MediaAccessStatus.Denied,
            SavePolicy.evaluateMediaAccess(30, readMediaVideo = false, readMediaImages = false, visualUserSelected = false, readExternal = false, writeExternal = false),
        )

        // API 26-28: READ_EXTERNAL_STORAGE + WRITE_EXTERNAL_STORAGE
        assertEquals(
            MediaAccessStatus.Granted,
            SavePolicy.evaluateMediaAccess(28, readMediaVideo = false, readMediaImages = false, visualUserSelected = false, readExternal = true, writeExternal = true),
        )
        assertEquals(
            MediaAccessStatus.Denied,
            SavePolicy.evaluateMediaAccess(28, readMediaVideo = false, readMediaImages = false, visualUserSelected = false, readExternal = true, writeExternal = false),
        )
    }

    @Test fun requiredPermissionsForApiDoesNotIncludeAllFilesAccess() {
        for (sdk in listOf(26, 28, 29, 32, 33, 34, 35, 37)) {
            val perms = SavePolicy.requiredPermissionsForApi(sdk)
            assertFalse(perms.contains("android.permission.MANAGE_EXTERNAL_STORAGE"))
            assertTrue(perms.isNotEmpty())
        }
    }

    @Test fun uniqueFileNameAvoidsDuplicatesCaseInsensitively() {
        val existing = setOf("clip-4k.mp4", "clip-4k (1).mp4")
        assertEquals("other.mp4", SavePolicy.uniqueFileName("other.mp4", existing))
        assertEquals("CLIP-4K (2).mp4", SavePolicy.uniqueFileName("CLIP-4K.mp4", existing))
        assertEquals("noext (1)", SavePolicy.uniqueFileName("noext", setOf("noext")))
    }

    @Test fun spaceAndHashChecksWorkCleanly() {
        assertTrue(SavePolicy.hasEnoughSpace(availableBytes = 200_000_000L, requiredBytes = 100_000_000L))
        assertFalse(SavePolicy.hasEnoughSpace(availableBytes = 101_000_000L, requiredBytes = 100_000_000L))
        assertTrue(SavePolicy.verifySha256("hello".toByteArray(), null))
        assertTrue(SavePolicy.verifySha256("hello".toByteArray(), "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"))
        assertFalse(SavePolicy.verifySha256("hello".toByteArray(), "deadbeef"))
    }
}
