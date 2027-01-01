package com.motionsalt.upscaler.ui.components

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.motionsalt.upscaler.ui.theme.Ms
import kotlin.math.cos
import kotlin.math.sin

/**
 * Custom geometric illustrations drawn in Compose Canvas — no stock art, no emoji, zero network assets.
 */
enum class IllustrationKind {
    UpscaleFrame,
    ConnectionNode,
    FilmStrip,
    Console,
    CheckShield,
    AlertCrest,
    BrowserWindow,
    SparkleCrest,
}

@Composable
fun MsIllustration(
    kind: IllustrationKind,
    modifier: Modifier = Modifier,
    size: Dp = 96.dp,
    accent: Color = MaterialTheme.colorScheme.primary,
) {
    val c = Ms.colors
    val muted = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f)
    val surface = MaterialTheme.colorScheme.surfaceContainerHigh
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cx = w / 2f
        val cy = h / 2f
        val stroke = w * 0.028f

        // Subtle atmospheric radial glow behind illustration
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(accent.copy(alpha = if (c.isDark) 0.22f else 0.14f), Color.Transparent),
                center = Offset(cx, cy),
                radius = w * 0.48f,
            ),
            radius = w * 0.48f,
            center = Offset(cx, cy),
        )

        when (kind) {
            IllustrationKind.UpscaleFrame -> {
                val frame = Size(w * 0.68f, h * 0.48f)
                val tl = Offset(cx - frame.width / 2f, cy - frame.height / 2f)
                drawRoundRect(surface, tl, frame, CornerRadius(w * 0.07f))
                drawRoundRect(accent.copy(alpha = 0.55f), tl, frame, CornerRadius(w * 0.07f), style = Stroke(stroke))
                // Pixel grid left side (raw)
                val step = w * 0.08f
                for (i in 1..2) {
                    val x = tl.x + step * i
                    drawLine(muted.copy(alpha = 0.35f), Offset(x, tl.y + h * 0.06f), Offset(x, tl.y + frame.height - h * 0.06f), stroke * 0.6f)
                }
                // Crisp diagonal enhance rays right side
                val rx = cx + w * 0.08f
                drawLine(accent, Offset(rx, tl.y + frame.height * 0.72f), Offset(rx + w * 0.18f, tl.y + frame.height * 0.28f), stroke * 1.15f, StrokeCap.Round)
                drawLine(c.brandSilver.copy(alpha = 0.75f), Offset(rx + w * 0.09f, tl.y + frame.height * 0.76f), Offset(rx + w * 0.21f, tl.y + frame.height * 0.46f), stroke * 0.85f, StrokeCap.Round)
                // Center fixed split line
                drawLine(c.brandSilver, Offset(cx, tl.y - h * 0.05f), Offset(cx, tl.y + frame.height + h * 0.05f), stroke, StrokeCap.Round)
                drawCircle(accent, w * 0.048f, Offset(cx, cy))
                drawCircle(c.brandSilver, w * 0.022f, Offset(cx, cy))
            }

            IllustrationKind.ConnectionNode -> {
                // Orbit arcs
                drawCircle(muted.copy(alpha = 0.30f), w * 0.35f, Offset(cx, cy), style = Stroke(stroke * 0.7f))
                drawArc(
                    color = accent.copy(alpha = 0.75f),
                    startAngle = -55f,
                    sweepAngle = 110f,
                    useCenter = false,
                    topLeft = Offset(cx - w * 0.35f, cy - w * 0.35f),
                    size = Size(w * 0.70f, w * 0.70f),
                    style = Stroke(stroke, cap = StrokeCap.Round),
                )
                drawArc(
                    color = accent.copy(alpha = 0.45f),
                    startAngle = 140f,
                    sweepAngle = 80f,
                    useCenter = false,
                    topLeft = Offset(cx - w * 0.25f, cy - w * 0.25f),
                    size = Size(w * 0.50f, w * 0.50f),
                    style = Stroke(stroke * 0.9f, cap = StrokeCap.Round),
                )
                // 3 paired nodes
                val n1 = Offset(cx - w * 0.20f, cy + h * 0.12f)
                val n2 = Offset(cx, cy - h * 0.18f)
                val n3 = Offset(cx + w * 0.20f, cy + h * 0.12f)
                drawLine(accent.copy(alpha = 0.55f), n1, n2, stroke * 0.8f)
                drawLine(accent.copy(alpha = 0.55f), n2, n3, stroke * 0.8f)
                drawLine(muted, n1, n3, stroke * 0.65f)
                listOf(n1, n2, n3).forEachIndexed { i, pt ->
                    drawCircle(surface, w * 0.085f, pt)
                    drawCircle(if (i == 1) accent else c.brandSilver, w * 0.085f, pt, style = Stroke(stroke))
                    drawCircle(if (i == 1) accent else accent.copy(alpha = 0.7f), w * 0.032f, pt)
                }
            }

            IllustrationKind.FilmStrip -> {
                val frame = Size(w * 0.66f, h * 0.46f)
                val tl = Offset(cx - frame.width / 2f, cy - frame.height / 2f)
                drawRoundRect(surface, tl, frame, CornerRadius(w * 0.06f))
                drawRoundRect(accent.copy(alpha = 0.6f), tl, frame, CornerRadius(w * 0.06f), style = Stroke(stroke))
                // Perforations top & bottom
                for (i in 0..3) {
                    val x = tl.x + w * 0.075f + i * w * 0.145f
                    drawRoundRect(muted, Offset(x, tl.y + h * 0.045f), Size(w * 0.07f, h * 0.045f), CornerRadius(3f))
                    drawRoundRect(muted, Offset(x, tl.y + frame.height - h * 0.09f), Size(w * 0.07f, h * 0.045f), CornerRadius(3f))
                }
                // Play chevron in center
                val path = Path().apply {
                    moveTo(cx - w * 0.055f, cy - h * 0.075f)
                    lineTo(cx + w * 0.085f, cy)
                    lineTo(cx - w * 0.055f, cy + h * 0.075f)
                    close()
                }
                drawPath(path, accent.copy(alpha = 0.9f))
            }

            IllustrationKind.Console -> {
                val box = Size(w * 0.68f, h * 0.50f)
                val tl = Offset(cx - box.width / 2f, cy - box.height / 2f)
                drawRoundRect(c.consoleBg, tl, box, CornerRadius(w * 0.07f))
                drawRoundRect(accent.copy(alpha = 0.5f), tl, box, CornerRadius(w * 0.07f), style = Stroke(stroke))
                // Prompt chevron
                val py = tl.y + h * 0.17f
                drawLine(accent, Offset(tl.x + w * 0.09f, py - h * 0.04f), Offset(tl.x + w * 0.145f, py), stroke, StrokeCap.Round)
                drawLine(accent, Offset(tl.x + w * 0.145f, py), Offset(tl.x + w * 0.09f, py + h * 0.04f), stroke, StrokeCap.Round)
                // Clean console lines
                drawRoundRect(accent.copy(alpha = 0.7f), Offset(tl.x + w * 0.20f, py - h * 0.014f), Size(w * 0.28f, h * 0.028f), CornerRadius(4f))
                drawRoundRect(muted, Offset(tl.x + w * 0.09f, py + h * 0.09f), Size(w * 0.44f, h * 0.024f), CornerRadius(4f))
                drawRoundRect(muted.copy(alpha = 0.7f), Offset(tl.x + w * 0.09f, py + h * 0.165f), Size(w * 0.30f, h * 0.024f), CornerRadius(4f))
            }

            IllustrationKind.CheckShield -> {
                drawCircle(accent.copy(alpha = 0.15f), w * 0.30f, Offset(cx, cy))
                drawCircle(accent, w * 0.28f, Offset(cx, cy), style = Stroke(stroke * 1.15f))
                val path = Path().apply {
                    moveTo(cx - w * 0.12f, cy + h * 0.005f)
                    lineTo(cx - w * 0.025f, cy + h * 0.10f)
                    lineTo(cx + w * 0.135f, cy - h * 0.085f)
                }
                drawPath(path, accent, style = Stroke(stroke * 1.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }

            IllustrationKind.AlertCrest -> {
                val p = Path().apply {
                    moveTo(cx, cy - h * 0.27f)
                    lineTo(cx + w * 0.28f, cy + h * 0.22f)
                    lineTo(cx - w * 0.28f, cy + h * 0.22f)
                    close()
                }
                drawPath(p, accent.copy(alpha = 0.14f))
                drawPath(p, accent, style = Stroke(stroke * 1.1f, join = StrokeJoin.Round))
                drawLine(accent, Offset(cx, cy - h * 0.08f), Offset(cx, cy + h * 0.06f), stroke * 1.35f, StrokeCap.Round)
                drawCircle(accent, stroke * 0.75f, Offset(cx, cy + h * 0.14f))
            }

            IllustrationKind.BrowserWindow -> {
                val box = Size(w * 0.70f, h * 0.52f)
                val tl = Offset(cx - box.width / 2f, cy - box.height / 2f)
                drawRoundRect(surface, tl, box, CornerRadius(w * 0.07f))
                drawRoundRect(accent.copy(alpha = 0.55f), tl, box, CornerRadius(w * 0.07f), style = Stroke(stroke))
                drawLine(muted.copy(alpha = 0.45f), Offset(tl.x, tl.y + h * 0.13f), Offset(tl.x + box.width, tl.y + h * 0.13f), stroke * 0.7f)
                // Window dots
                repeat(3) { i ->
                    drawCircle(if (i == 0) accent else muted, w * 0.02f, Offset(tl.x + w * 0.08f + i * w * 0.06f, tl.y + h * 0.065f))
                }
                // Globe crosshair
                drawCircle(accent.copy(alpha = 0.75f), w * 0.12f, Offset(cx, cy + h * 0.065f), style = Stroke(stroke * 0.85f))
                drawLine(accent.copy(alpha = 0.55f), Offset(cx - w * 0.12f, cy + h * 0.065f), Offset(cx + w * 0.12f, cy + h * 0.065f), stroke * 0.7f)
                drawOval(
                    color = accent.copy(alpha = 0.55f),
                    topLeft = Offset(cx - w * 0.055f, cy + h * 0.065f - w * 0.12f),
                    size = Size(w * 0.11f, w * 0.24f),
                    style = Stroke(stroke * 0.7f),
                )
            }

            IllustrationKind.SparkleCrest -> {
                // Orbit ring + 4-point metallic star + subtle satellite dots (zero emoji)
                drawCircle(accent.copy(alpha = 0.35f), w * 0.30f, Offset(cx, cy), style = Stroke(stroke * 0.75f))
                val star = Path().apply {
                    val outer = w * 0.24f
                    val inner = w * 0.065f
                    for (i in 0..7) {
                        val r = if (i % 2 == 0) outer else inner
                        val angle = Math.toRadians((i * 45 - 90).toDouble())
                        val x = cx + (r * cos(angle)).toFloat()
                        val y = cy + (r * sin(angle)).toFloat()
                        if (i == 0) moveTo(x, y) else lineTo(x, y)
                    }
                    close()
                }
                drawPath(
                    star,
                    Brush.linearGradient(
                        listOf(c.brandSilver, accent),
                        start = Offset(cx - w * 0.15f, cy - h * 0.15f),
                        end = Offset(cx + w * 0.15f, cy + h * 0.15f),
                    ),
                )
                drawCircle(c.brandSilver.copy(alpha = 0.85f), w * 0.025f, Offset(cx + w * 0.23f, cy - h * 0.21f))
                drawCircle(accent.copy(alpha = 0.85f), w * 0.018f, Offset(cx - w * 0.26f, cy + h * 0.17f))
            }
        }
    }
}

/** Smooth shimmer brush respecting reduced motion. */
@Composable
fun rememberShimmerBrush(active: Boolean = true): Brush {
    val c = Ms.colors
    if (!active || Ms.reducedMotion) {
        return SolidColor(c.shimmerBase)
    }
    val tr = rememberInfiniteTransition(label = "ms_shimmer")
    val x by tr.animateFloat(
        initialValue = -300f,
        targetValue = 900f,
        animationSpec = infiniteRepeatable(tween(1300, easing = LinearEasing)),
        label = "ms_shimmer_x",
    )
    return Brush.linearGradient(
        colors = listOf(c.shimmerBase, c.shimmerHighlight, c.shimmerBase),
        start = Offset(x, 0f),
        end = Offset(x + 360f, 180f),
    )
}

/** Subtle top-edge specular sheen drawn inside cards for machined hardware depth (zero blur). */
fun Modifier.topSpecularEdge(
    color: Color,
    cornerRadius: Dp = 22.dp,
): Modifier = drawWithContent {
    drawContent()
    val r = cornerRadius.toPx()
    drawLine(
        brush = Brush.horizontalGradient(
            colors = listOf(Color.Transparent, color, Color.Transparent),
            startX = r * 0.5f,
            endX = size.width - r * 0.5f,
        ),
        start = Offset(r * 0.65f, 1f),
        end = Offset(size.width - r * 0.65f, 1f),
        strokeWidth = 1.25f,
    )
}

/** Deep sapphire diagonal gradient + single cheap radial glow for Hero cards. */
@Composable
fun Modifier.msHeroBackdrop(
    cornerRadius: Dp = 28.dp,
    glowAccent: Color = Ms.colors.heroGlow,
): Modifier {
    val c = Ms.colors
    return this
        .clip(androidx.compose.foundation.shape.RoundedCornerShape(cornerRadius))
        .drawBehind {
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(c.heroGradientStart, c.heroGradientMid, c.heroGradientEnd),
                    start = Offset(0f, 0f),
                    end = Offset(size.width, size.height),
                ),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(glowAccent, Color.Transparent),
                    center = Offset(size.width * 0.88f, size.height * 0.14f),
                    radius = size.maxDimension * 0.72f,
                ),
                radius = size.maxDimension * 0.72f,
                center = Offset(size.width * 0.88f, size.height * 0.14f),
            )
        }
        .topSpecularEdge(c.heroHighlight, cornerRadius)
}

/** Calm breathing status dot for live sessions / active jobs; static under reduce motion. */
@Composable
fun LivePulseDot(
    color: Color,
    active: Boolean = true,
    size: Dp = 8.dp,
    modifier: Modifier = Modifier,
) {
    val reduced = Ms.reducedMotion
    val pulse by if (active && !reduced) {
        val tr = rememberInfiniteTransition(label = "live_dot")
        tr.animateFloat(
            initialValue = 0.25f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(1600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "live_dot_alpha",
        )
    } else {
        remember { mutableFloatStateOf(0.55f) }
    }
    Box(modifier.size(size * 2.1f), contentAlignment = Alignment.Center) {
        if (active) {
            Box(
                Modifier
                    .size(size * (1.25f + 0.75f * pulse))
                    .clip(CircleShape)
                    .background(color.copy(alpha = 0.28f * (1.15f - pulse * 0.65f))),
            )
        }
        Box(
            Modifier
                .size(size)
                .clip(CircleShape)
                .background(color),
        )
    }
}

/** Tabular count-up number for hero KPIs (percent, fps, frame counts). Instant when reduce motion is on. */
@Composable
fun AnimatedNumber(
    target: Float,
    modifier: Modifier = Modifier,
    style: TextStyle = LocalTextStyle.current,
    color: Color = Color.Unspecified,
    formatter: (Float) -> String = { "${it.toInt()}" },
) {
    val value by if (Ms.reducedMotion) {
        remember(target) { mutableFloatStateOf(target) }
    } else {
        animateFloatAsState(
            targetValue = target,
            animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
            label = "animated_number",
        )
    }
    Text(
        text = formatter(value),
        modifier = modifier,
        style = style.copy(fontFeatureSettings = "tnum"),
        color = color,
        maxLines = 1,
    )
}
