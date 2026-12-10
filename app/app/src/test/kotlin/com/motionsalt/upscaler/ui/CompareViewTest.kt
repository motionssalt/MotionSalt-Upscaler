package com.motionsalt.upscaler.ui

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.motionsalt.upscaler.ui.theme.MsTheme
import com.motionsalt.upscaler.ui.theme.ThemeChoice
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = android.app.Application::class)
class CompareViewTest {
    @get:Rule val compose = createComposeRule()

    private fun solid(w: Int, h: Int, color: Int) =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.asImageBitmap()

    @Test fun zoomAndPanKeepDividerAndClipFixedOnScreen() {
        val before = solid(400, 200, AndroidColor.rgb(220, 40, 40))
        val after = solid(400, 200, AndroidColor.rgb(30, 90, 220))
        compose.setContent {
            MsTheme(ThemeChoice.Dark) {
                Surface {
                    Box(Modifier.width(360.dp)) {
                        CompareView(after = after, before = before, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        }
        compose.waitForIdle()

        val initialBounds = compose.onNodeWithTag("compare_handle", useUnmergedTree = true).getBoundsInRoot()
        val initialCenterX = (initialBounds.left.value + initialBounds.right.value) / 2f

        // Pinch to zoom in (~3x) and pan away from center on the image area (avoiding the center handle)
        compose.onNodeWithTag("compare").performTouchInput {
            pinch(
                start0 = Offset(width * 0.2f, height * 0.3f),
                end0 = Offset(width * 0.05f, height * 0.1f),
                start1 = Offset(width * 0.3f, height * 0.3f),
                end1 = Offset(width * 0.45f, height * 0.5f),
            )
            swipe(
                start = Offset(width * 0.8f, height * 0.5f),
                end = Offset(width * 0.6f, height * 0.7f),
            )
        }
        compose.waitForIdle()

        val afterZoomBounds = compose.onNodeWithTag("compare_handle", useUnmergedTree = true).getBoundsInRoot()
        val afterZoomCenterX = (afterZoomBounds.left.value + afterZoomBounds.right.value) / 2f
        assertEquals("divider screen X must not move on zoom/pan", initialCenterX, afterZoomCenterX, 1.5f)
        assertEquals("divider width must stay unscaled", initialBounds.right.value - initialBounds.left.value, afterZoomBounds.right.value - afterZoomBounds.left.value, 1.5f)

        // Verify actual rendered pixels: left of divider is before (red), right of divider is after (blue)
        val bmp = compose.onNodeWithTag("compare").captureToImage().asAndroidBitmap()
        val y = bmp.height / 2
        val leftPixel = bmp.getPixel((bmp.width * 0.25f).toInt(), y)
        val rightPixel = bmp.getPixel((bmp.width * 0.75f).toInt(), y)
        assertTrue("left side must show before (red), got ${Integer.toHexString(leftPixel)}", AndroidColor.red(leftPixel) > 150 && AndroidColor.blue(leftPixel) < 80)
        assertTrue("right side must show after (blue), got ${Integer.toHexString(rightPixel)}", AndroidColor.blue(rightPixel) > 150 && AndroidColor.red(rightPixel) < 80)

        // Dragging the handle itself moves the split position while still zoomed
        compose.onNodeWithTag("compare_handle", useUnmergedTree = true).performTouchInput {
            swipeRight(startX = centerX, endX = centerX + 90f)
        }
        compose.waitForIdle()
        val draggedBounds = compose.onNodeWithTag("compare_handle", useUnmergedTree = true).getBoundsInRoot()
        val draggedCenterX = (draggedBounds.left.value + draggedBounds.right.value) / 2f
        assertTrue("dragging handle must move split right: $draggedCenterX vs $afterZoomCenterX", draggedCenterX > afterZoomCenterX + 20f)

        // After dragging right (~75%), pixel at 60% width is now before (red)
        val bmpAfterDrag = compose.onNodeWithTag("compare").captureToImage().asAndroidBitmap()
        val midRightPixel = bmpAfterDrag.getPixel((bmpAfterDrag.width * 0.58f).toInt(), y)
        assertTrue("expanded before side must show red at 58% width", AndroidColor.red(midRightPixel) > 150)

        // Double-tap resets zoom without breaking or jumping divider back
        compose.onNodeWithTag("compare").performTouchInput { doubleClick(Offset(width * 0.2f, height * 0.5f)) }
        compose.waitForIdle()
        val afterDoubleTapBounds = compose.onNodeWithTag("compare_handle", useUnmergedTree = true).getBoundsInRoot()
        val afterDoubleTapCenterX = (afterDoubleTapBounds.left.value + afterDoubleTapBounds.right.value) / 2f
        assertEquals("double tap reset must preserve divider position", draggedCenterX, afterDoubleTapCenterX, 1.5f)
    }

    @Test fun zoomClampingAndPanBoundsAreBounded() {
        val z1 = applyZoomPan(ZoomPan(1f, Offset.Zero), Offset(100f, 50f), Offset(40f, 40f), 10f, 200f, 100f)
        assertEquals(6f, z1.scale, 0.001f)
        assertTrue(z1.offset.x in -500f..500f)
        assertTrue(z1.offset.y in -250f..250f)

        val zMin = applyZoomPan(z1, Offset(100f, 50f), Offset(0f, 0f), 0.05f, 200f, 100f)
        assertEquals(1f, zMin.scale, 0.001f)
        assertEquals(Offset.Zero, zMin.offset)
    }
}
