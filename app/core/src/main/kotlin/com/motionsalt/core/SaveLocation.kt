package com.motionsalt.core

import java.security.MessageDigest

const val DEFAULT_SAVE_FOLDER_NAME = "MotionSalt Upscaler"

enum class SaveTarget { SafTree, MediaStoreDownloads, LegacyDownloads }

enum class FallbackReason { None, UnwritableTree }

enum class StorageFixReason { RequestLegacyPermission }

data class SavePlan(
    val target: SaveTarget,
    val folderName: String,
    val treeUri: String?,
    val fallbackReason: FallbackReason,
)

sealed interface StorageReadiness {
    data class Ready(val plan: SavePlan) : StorageReadiness
    data class NeedsFix(val reason: StorageFixReason) : StorageReadiness
}

/**
 * Pure save-destination and fallback rules for outputs across Android versions.
 * - Android 10+ (API >= 29): saves to public Downloads/MotionSalt Upscaler via MediaStore without broad permission.
 * - Android 8–9 (API <= 28): saves to Downloads/MotionSalt Upscaler via legacy storage if WRITE_EXTERNAL_STORAGE is granted.
 * - Optional SAF tree grant overrides default while valid; if revoked/unwritable, falls back to the default folder instead of failing.
 */
object SavePolicy {
    fun evaluate(
        sdkInt: Int,
        savedTreeUri: String?,
        treeWritable: Boolean,
        legacyWriteGranted: Boolean,
    ): StorageReadiness {
        val hadSavedTree = !savedTreeUri.isNullOrBlank()
        if (hadSavedTree && treeWritable) {
            return StorageReadiness.Ready(
                SavePlan(
                    target = SaveTarget.SafTree,
                    folderName = DEFAULT_SAVE_FOLDER_NAME,
                    treeUri = savedTreeUri,
                    fallbackReason = FallbackReason.None,
                )
            )
        }
        val fallback = if (hadSavedTree) FallbackReason.UnwritableTree else FallbackReason.None
        if (sdkInt >= 29) {
            return StorageReadiness.Ready(
                SavePlan(
                    target = SaveTarget.MediaStoreDownloads,
                    folderName = DEFAULT_SAVE_FOLDER_NAME,
                    treeUri = null,
                    fallbackReason = fallback,
                )
            )
        }
        if (legacyWriteGranted) {
            return StorageReadiness.Ready(
                SavePlan(
                    target = SaveTarget.LegacyDownloads,
                    folderName = DEFAULT_SAVE_FOLDER_NAME,
                    treeUri = null,
                    fallbackReason = fallback,
                )
            )
        }
        return StorageReadiness.NeedsFix(StorageFixReason.RequestLegacyPermission)
    }

    /** Generates a non-colliding filename (e.g. `clip (1).mp4`) for SAF / legacy directories. */
    fun uniqueFileName(desired: String, existingLower: Set<String>): String {
        val clean = desired.trim().ifBlank { "MotionSalt-result" }
        val normalized = existingLower.mapTo(HashSet(existingLower.size)) { it.lowercase() }
        if (clean.lowercase() !in normalized) return clean
        val dot = clean.lastIndexOf('.')
        val (stem, ext) = if (dot > 0 && dot < clean.length - 1) {
            clean.substring(0, dot) to clean.substring(dot)
        } else {
            clean to ""
        }
        for (i in 1..9999) {
            val candidate = "$stem ($i)$ext"
            if (candidate.lowercase() !in normalized) return candidate
        }
        return "${stem}_${System.currentTimeMillis()}$ext"
    }

    fun hasEnoughSpace(availableBytes: Long, requiredBytes: Long, marginBytes: Long = 16L * 1024L * 1024L): Boolean {
        if (requiredBytes <= 0L) return true
        return availableBytes >= requiredBytes + marginBytes
    }

    fun verifySha256(actualBytes: ByteArray, expectedHex: String?): Boolean {
        if (expectedHex.isNullOrBlank()) return true
        val digest = MessageDigest.getInstance("SHA-256").digest(actualBytes)
        val actualHex = digest.joinToString("") { "%02x".format(it) }
        return actualHex.equals(expectedHex.trim(), ignoreCase = true)
    }
}
