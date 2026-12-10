package com.motionsalt.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SavePolicyTest {
    @Test fun android10PlusUsesMediaStoreDefaultWithoutLegacyPermission() {
        val res = SavePolicy.evaluate(sdkInt = 29, savedTreeUri = null, treeWritable = false, legacyWriteGranted = false)
        assertTrue(res is StorageReadiness.Ready)
        val plan = (res as StorageReadiness.Ready).plan
        assertEquals(SaveTarget.MediaStoreDownloads, plan.target)
        assertEquals("MotionSalt Upscaler", plan.folderName)
        assertEquals(FallbackReason.None, plan.fallbackReason)
        assertNull(plan.treeUri)
    }

    @Test fun android9AndBelowRequireWritePermissionUnlessSafTreeValid() {
        val blocked = SavePolicy.evaluate(sdkInt = 28, savedTreeUri = null, treeWritable = false, legacyWriteGranted = false)
        assertEquals(StorageReadiness.NeedsFix(StorageFixReason.RequestLegacyPermission), blocked)

        val granted = SavePolicy.evaluate(sdkInt = 28, savedTreeUri = null, treeWritable = false, legacyWriteGranted = true)
        val plan = (granted as StorageReadiness.Ready).plan
        assertEquals(SaveTarget.LegacyDownloads, plan.target)
        assertEquals("MotionSalt Upscaler", plan.folderName)
        assertEquals(FallbackReason.None, plan.fallbackReason)
    }

    @Test fun validSafTreeWinsOnAnyApiLevel() {
        val res = SavePolicy.evaluate(sdkInt = 35, savedTreeUri = "content://tree/abc", treeWritable = true, legacyWriteGranted = false)
        val plan = (res as StorageReadiness.Ready).plan
        assertEquals(SaveTarget.SafTree, plan.target)
        assertEquals("content://tree/abc", plan.treeUri)
        assertEquals(FallbackReason.None, plan.fallbackReason)
    }

    @Test fun invalidSafTreeFallsBackToDefaultFolderAndReportsReason() {
        val api33Fallback = SavePolicy.evaluate(sdkInt = 33, savedTreeUri = "content://tree/lost", treeWritable = false, legacyWriteGranted = false)
        val plan33 = (api33Fallback as StorageReadiness.Ready).plan
        assertEquals(SaveTarget.MediaStoreDownloads, plan33.target)
        assertEquals(FallbackReason.UnwritableTree, plan33.fallbackReason)
        assertNull(plan33.treeUri)

        val api28Fallback = SavePolicy.evaluate(sdkInt = 28, savedTreeUri = "content://tree/lost", treeWritable = false, legacyWriteGranted = true)
        val plan28 = (api28Fallback as StorageReadiness.Ready).plan
        assertEquals(SaveTarget.LegacyDownloads, plan28.target)
        assertEquals(FallbackReason.UnwritableTree, plan28.fallbackReason)

        val api28NoPerm = SavePolicy.evaluate(sdkInt = 28, savedTreeUri = "content://tree/lost", treeWritable = false, legacyWriteGranted = false)
        assertEquals(StorageReadiness.NeedsFix(StorageFixReason.RequestLegacyPermission), api28NoPerm)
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
