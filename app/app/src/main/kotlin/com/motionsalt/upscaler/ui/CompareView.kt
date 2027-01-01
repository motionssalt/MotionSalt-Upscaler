package com.motionsalt.upscaler.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.ui.theme.Ms
import com.motionsalt.upscaler.ui.theme.MsEyebrow
import kotlin.math.roundToInt

internal data class ZoomPan(val scale: Float = 1f, val offset: Offset = Offset.Zero)

internal fun applyZoomPan(
    cur: ZoomPan,
    centroid: Offset,
    pan: Offset,
    zoom: Float,
    widthPx: Float,
    heightPx: Float,
    minScale: Float = 1f,
    maxScale: Float = 6f,
): ZoomPan {
    val newScale = (cur.scale * zoom).coerceIn(minScale, maxScale)
    if (newScale <= 1.001f) return ZoomPan(1f, Offset.Zero)
    val ratio = newScale / cur.scale
    val cx = widthPx / 2f
    val cy = heightPx / 2f
    val rawX = (cur.offset.x - (centroid.x - cx)) * ratio + (centroid.x - cx) + pan.x
    val rawY = (cur.offset.y - (centroid.y - cy)) * ratio + (centroid.y - cy) + pan.y
    val maxX = widthPx * (newScale - 1f) / 2f
    val maxY = heightPx * (newScale - 1f) / 2f
    return ZoomPan(
        scale = newScale,
        offset = Offset(rawX.coerceIn(-maxX, maxX), rawY.coerceIn(-maxY, maxY)),
    )
}

/**
 * Before/after slider with pinch-zoom and pan. With [before] == null it is a plain zoomable image.
 * The split boundary and divider handle stay fixed in viewport coordinates while both images zoom/pan underneath.
 */
@Composable
fun CompareView(after: ImageBitmap, before: ImageBitmap?, modifier: Modifier = Modifier) {
    var frac by remember { mutableFloatStateOf(0.5f) }
    var view by remember { mutableStateOf(ZoomPan()) }
    val a11y = stringResource(R.string.preview_compare_a11y)
    val density = LocalDensity.current
    val halfHandlePx = with(density) { 24.dp.roundToPx() }
    val shape = RoundedCornerShape(18.dp)
    val mc = Ms.colors
    val cs = MaterialTheme.colorScheme

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .aspectRatio(after.width.toFloat() / after.height.toFloat())
            .clip(shape)
            .background(Color(0xFF030407))
            .border(1.dp, mc.heroBorder, shape)
            .testTag("compare")
            .semantics { contentDescription = a11y },
    ) {
        val wPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val hPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { view = ZoomPan() })
                }
                .pointerInput(wPx, hPx) {
                    detectTransformGestures { centroid, pan, zoom, _ ->
                        view = applyZoomPan(view, centroid, pan, zoom, wPx, hPx)
                    }
                },
        ) {
            val layerMod = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = view.scale
                    scaleY = view.scale
                    translationX = view.offset.x
                    translationY = view.offset.y
                }
            Image(after, null, layerMod.testTag("after_image"), contentScale = ContentScale.FillBounds)
            if (before != null) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .drawWithContent {
                            clipRect(right = size.width * frac) {
                                this@drawWithContent.drawContent()
                            }
                        }
                        .testTag("before_clip"),
                ) {
                    Image(before, null, layerMod.testTag("before_image"), contentScale = ContentScale.FillBounds)
                }
            }
        }
        if (before != null) {
            Box(
                Modifier
                    .offset { IntOffset((wPx * frac).roundToInt() - halfHandlePx, 0) }
                    .width(48.dp)
                    .fillMaxHeight()
                    .pointerInput(wPx) {
                        detectDragGestures { change, drag ->
                            change.consume()
                            frac = (frac + drag.x / wPx).coerceIn(0.02f, 0.98f)
                        }
                    }
                    .testTag("compare_handle"),
                contentAlignment = Alignment.Center,
            ) {
                // Crisp divider line with subtle outer dark edge for contrast on bright anime frames
                Box(Modifier.width(4.dp).fillMaxHeight().background(Color(0x55000000)))
                Box(Modifier.width(2.dp).fillMaxHeight().background(Color(0xFFEAF1FA)))
                // Precision metallic circular drag handle
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color(0xE60B1018))
                        .border(1.5.dp, cs.primary, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("‹ ›", color = Color(0xFFEAF1FA), style = MaterialTheme.typography.labelLarge)
                }
            }
            Tag(stringResource(R.string.preview_before), Modifier.align(Alignment.TopStart))
            Tag(stringResource(R.string.preview_after), Modifier.align(Alignment.TopEnd))
        }
    }
}

@Composable
private fun Tag(text: String, modifier: Modifier) {
    Text(
        text.uppercase(),
        modifier
            .padding(10.dp)
            .clip(CircleShape)
            .background(Color(0xCC06090F))
            .border(1.dp, Color(0x40D8EBFF), CircleShape)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        color = Color(0xFFEAF1FA),
        style = MsEyebrow,
    )
}
