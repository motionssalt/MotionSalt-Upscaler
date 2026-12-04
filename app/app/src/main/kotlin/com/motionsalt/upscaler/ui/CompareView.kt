package com.motionsalt.upscaler.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.motionsalt.upscaler.R

/** Before/after slider with pinch-zoom and pan. With [before] == null it is a plain zoomable image. */
@Composable
fun CompareView(after: ImageBitmap, before: ImageBitmap?, modifier: Modifier = Modifier) {
    var frac by remember { mutableFloatStateOf(0.5f) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val a11y = stringResource(R.string.preview_compare_a11y)
    BoxWithConstraints(
        modifier.fillMaxWidth().aspectRatio(after.width.toFloat() / after.height.toFloat()).clip(MaterialTheme.shapes.large)
            .background(Color.Black).testTag("compare").semantics { contentDescription = a11y },
    ) {
        val wPx = constraints.maxWidth.toFloat()
        Box(
            Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = { scale = 1f; offset = Offset.Zero })
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        scale = (scale * zoom).coerceIn(1f, 6f)
                        offset = if (scale <= 1.001f) Offset.Zero else Offset((offset.x + pan.x * scale).coerceIn(-wPx * (scale - 1), wPx * (scale - 1)), (offset.y + pan.y * scale).coerceIn(-wPx * (scale - 1), wPx * (scale - 1)))
                    }
                }
                .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
        ) {
            Image(after, null, Modifier.fillMaxSize().testTag("after_image"), contentScale = ContentScale.FillBounds)
            if (before != null) {
                Image(
                    before, null,
                    Modifier.fillMaxSize().testTag("before_image").drawWithContent { clipRect(right = size.width * frac) { this@drawWithContent.drawContent() } },
                    contentScale = ContentScale.FillBounds,
                )
                val x = with(androidx.compose.ui.platform.LocalDensity.current) { (wPx * frac).toDp() }
                Box(Modifier.offset(x = x - 24.dp).width(48.dp).fillMaxHeight().pointerInput(Unit) {
                    detectDragGestures { change, drag -> change.consume(); frac = (frac + drag.x / wPx).coerceIn(0.02f, 0.98f) }
                }.testTag("compare_handle"), contentAlignment = Alignment.Center) {
                    Box(Modifier.width(2.dp).fillMaxHeight().background(Color.White))
                    Box(Modifier.size(36.dp).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
                        Text("‹ ›", color = Color.Black, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
        if (before != null) {
            Tag(stringResource(R.string.preview_before), Modifier.align(Alignment.TopStart))
            Tag(stringResource(R.string.preview_after), Modifier.align(Alignment.TopEnd))
        }
    }
}

@Composable
private fun Tag(text: String, modifier: Modifier) {
    Text(text, modifier.padding(8.dp).clip(CircleShape).background(Color(0x99000000)).padding(horizontal = 10.dp, vertical = 4.dp), color = Color.White, style = MaterialTheme.typography.labelMedium)
}
