package com.motionsalt.upscaler.ui

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.motionsalt.core.ImageBounds

/**
 * Decodes with a bounded sample size. Returns null (never throws) when the bytes are not an image or memory runs out;
 * callers must show an error state for null instead of an empty box (the old invisible-preview bug).
 */
fun decodeBounded(bytes: ByteArray, maxSide: Int = 2048): ImageBitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null
    else BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = ImageBounds.sampleSize(bounds.outWidth, bounds.outHeight, maxSide) })?.asImageBitmap()
} catch (e: OutOfMemoryError) { null } catch (e: Exception) { null }
