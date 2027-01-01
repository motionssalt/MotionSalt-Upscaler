@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
package com.motionsalt.upscaler.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.motionsalt.core.LinkState
import com.motionsalt.core.Liveness
import com.motionsalt.core.formatDurationShort
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.ui.theme.Ms
import com.motionsalt.upscaler.ui.theme.MsEyebrow
import com.motionsalt.upscaler.ui.theme.MsMono
import com.motionsalt.upscaler.ui.theme.MsMonoSmall

enum class Tone { Neutral, Success, Warning, Error, Info }
enum class BtnStyle { Filled, Tonal, Outlined, Text }

@Composable
fun rememberHaptics(): (HapticFeedbackType) -> Unit {
    val h = LocalHapticFeedback.current
    return remember(h) { { t -> runCatching { h.performHapticFeedback(t) } } }
}

/**
 * Primary interactive control. Filled buttons carry a refined metallic cobalt gradient
 * with subtle top specular sheen; press morphs corner radius 28dp -> 14dp unless reduce motion is on.
 */
@Composable
fun MsButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: BtnStyle = BtnStyle.Filled,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
    loadingText: String? = null,
    large: Boolean = false,
    danger: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val mc = Ms.colors
    val reduced = Ms.reducedMotion
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val corner by animateDpAsState(
        targetValue = if (pressed && !reduced) 14.dp else 28.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "btn_corner",
    )
    val shape = RoundedCornerShape(corner)
    val height = if (large) 56.dp else 48.dp
    val showText = if (loading && loadingText != null) loadingText else text
    val isActive = enabled && !loading
    val fg = when {
        danger && style == BtnStyle.Filled -> cs.onError
        danger -> cs.error
        style == BtnStyle.Filled -> cs.onPrimary
        style == BtnStyle.Tonal -> cs.onPrimaryContainer
        style == BtnStyle.Outlined -> cs.onSurface
        else -> cs.primary
    }
    val content: @Composable RowScope.() -> Unit = {
        if (loading) {
            CircularProgressIndicator(
                Modifier.size(18.dp),
                color = if (isActive) fg else cs.onSurfaceVariant,
                strokeWidth = 2.dp,
            )
        } else if (icon != null) {
            Icon(icon, null, Modifier.size(18.dp))
        }
        if (loading || icon != null) Spacer(Modifier.width(8.dp))
        Text(
            showText,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }

    when (style) {
        BtnStyle.Filled -> {
            val useGradient = !danger && isActive
            val bgModifier = if (useGradient) {
                Modifier
                    .clip(shape)
                    .background(Brush.horizontalGradient(listOf(mc.ctaGradientStart, mc.ctaGradientEnd)))
                    .topSpecularEdge(Color.White.copy(alpha = 0.28f), corner)
            } else Modifier
            Button(
                onClick = onClick,
                modifier = modifier.heightIn(min = height).then(bgModifier),
                enabled = isActive,
                shape = shape,
                interactionSource = src,
                elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
                contentPadding = PaddingValues(horizontal = if (large) 24.dp else 20.dp, vertical = 12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = when {
                        useGradient -> Color.Transparent
                        danger -> cs.error
                        else -> cs.primary
                    },
                    contentColor = fg,
                    disabledContainerColor = cs.surfaceContainerHighest,
                    disabledContentColor = cs.onSurfaceVariant,
                ),
                content = content,
            )
        }
        BtnStyle.Tonal -> FilledTonalButton(
            onClick = onClick,
            modifier = modifier.heightIn(min = height),
            enabled = isActive,
            shape = shape,
            interactionSource = src,
            border = BorderStroke(1.dp, if (danger) cs.error.copy(alpha = 0.25f) else mc.cardBorder),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
            colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = if (danger) cs.errorContainer.copy(alpha = 0.7f) else cs.primaryContainer.copy(alpha = if (mc.isDark) 0.72f else 0.90f),
                contentColor = fg,
                disabledContainerColor = cs.surfaceContainerHigh,
                disabledContentColor = cs.onSurfaceVariant,
            ),
            content = content,
        )
        BtnStyle.Outlined -> OutlinedButton(
            onClick = onClick,
            modifier = modifier.heightIn(min = height),
            enabled = isActive,
            shape = shape,
            interactionSource = src,
            border = BorderStroke(1.dp, if (danger) cs.error.copy(alpha = 0.55f) else cs.outline.copy(alpha = 0.5f)),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = fg),
            content = content,
        )
        BtnStyle.Text -> TextButton(
            onClick = onClick,
            modifier = modifier.heightIn(min = 48.dp),
            enabled = isActive,
            shape = shape,
            interactionSource = src,
            colors = ButtonDefaults.textButtonColors(contentColor = fg),
            content = content,
        )
    }
}

@Composable
fun MsIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp).semantics { contentDescription = label },
    ) { Icon(icon, label, Modifier.size(22.dp), tint = if (enabled) tint else tint.copy(alpha = 0.38f)) }
}

/**
 * Standard machined card with layered tonal surface, 1dp hairline border,
 * and subtle top specular edge highlight (zero blur, locked 60/120fps).
 */
@Composable
fun MsCard(
    modifier: Modifier = Modifier,
    container: Color = MaterialTheme.colorScheme.surfaceContainer,
    padding: Dp = 20.dp,
    cornerRadius: Dp = 22.dp,
    borderColor: Color = Ms.colors.cardBorder,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val mc = Ms.colors
    val reduced = Ms.reducedMotion
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (onClick != null && pressed && !reduced) 0.985f else 1f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "card_scale",
    )
    val shape = RoundedCornerShape(cornerRadius)
    val inner: @Composable () -> Unit = {
        Column(
            Modifier.fillMaxWidth().padding(padding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
    val mod = modifier
        .fillMaxWidth()
        .scale(scale)
        .clip(shape)
        .topSpecularEdge(mc.cardHighlight, cornerRadius)
    val border = BorderStroke(1.dp, borderColor)
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = mod,
            shape = shape,
            color = container,
            border = border,
            interactionSource = src,
            content = inner,
        )
    } else {
        Surface(
            modifier = mod,
            shape = shape,
            color = container,
            border = border,
            content = inner,
        )
    }
}

/**
 * Focal hero container — use at most one per screen.
 * Carries a deep sapphire diagonal gradient, restrained radial glow, and luminous hairline border.
 */
@Composable
fun HeroCard(
    modifier: Modifier = Modifier,
    container: Color = Color.Unspecified,
    glowColor: Color = Ms.colors.heroGlow,
    padding: Dp = 18.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val mc = Ms.colors
    val useCustom = container != Color.Unspecified
    val shape = RoundedCornerShape(28.dp)
    val mod = if (useCustom) {
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(container)
            .border(1.dp, mc.heroBorder, shape)
            .topSpecularEdge(mc.heroHighlight, 28.dp)
    } else {
        modifier
            .fillMaxWidth()
            .msHeroBackdrop(28.dp, glowColor)
            .border(1.dp, mc.heroBorder, shape)
    }
    Box(mod) {
        Column(
            Modifier.fillMaxWidth().padding(padding),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@Composable
fun CardTitle(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified) = Text(
    text = text,
    modifier = modifier.semantics { heading() },
    style = MaterialTheme.typography.titleMedium,
    color = color,
)

/** Wide-tracked uppercase micro-header used above card groups and stat labels. */
@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier, trailing: String? = null, uppercase: Boolean = true) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (uppercase) text.uppercase() else text,
            modifier = Modifier.semantics { heading() },
            style = MsEyebrow,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (trailing != null) {
            Text(
                trailing,
                style = MsMonoSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun toneColors(tone: Tone): Pair<Color, Color> {
    val cs = MaterialTheme.colorScheme; val mc = Ms.colors
    return when (tone) {
        Tone.Success -> mc.successContainer to mc.onSuccessContainer
        Tone.Warning -> mc.warningContainer to mc.onWarningContainer
        Tone.Error -> cs.errorContainer to cs.onErrorContainer
        Tone.Info -> mc.infoContainer to mc.onInfoContainer
        Tone.Neutral -> cs.surfaceContainerHighest to cs.onSurfaceVariant
    }
}

@Composable
private fun toneAccent(tone: Tone): Color {
    val cs = MaterialTheme.colorScheme; val mc = Ms.colors
    return when (tone) {
        Tone.Success -> mc.success
        Tone.Warning -> mc.warning
        Tone.Error -> cs.error
        Tone.Info -> mc.info
        Tone.Neutral -> cs.onSurfaceVariant
    }
}

/** Compact status pill — icon + word + low-alpha border (never colour-only). */
@Composable
fun StatusPill(
    label: String,
    tone: Tone,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier,
    live: Boolean = false,
) {
    val (bg, fg) = toneColors(tone)
    val accent = toneAccent(tone)
    val ic = icon ?: when (tone) {
        Tone.Success -> Icons.Rounded.CheckCircle
        Tone.Warning -> Icons.Rounded.Warning
        Tone.Error -> MsIcons.Error
        Tone.Info -> MsIcons.Bolt
        Tone.Neutral -> Icons.Rounded.Info
    }
    val spoken = stringResource(R.string.a11y_status, label)
    Row(
        modifier
            .semantics { contentDescription = spoken }
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, accent.copy(alpha = 0.28f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (live) {
            LivePulseDot(accent, active = true, size = 6.dp)
        } else {
            Icon(ic, null, Modifier.size(13.dp), tint = fg)
        }
        Text(label, style = MaterialTheme.typography.labelSmall, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun LivenessChip(liveness: Liveness, quietSeconds: Int? = null, modifier: Modifier = Modifier) {
    val (tone, live) = when (liveness) {
        Liveness.Live -> Tone.Success to true
        Liveness.Quiet -> Tone.Info to false
        Liveness.Stalled -> Tone.Warning to false
        Liveness.Offline -> Tone.Error to false
        Liveness.Idle -> Tone.Neutral to false
    }
    val text = if (liveness == Liveness.Quiet && quietSeconds != null) stringResource(R.string.a11y_quiet, quietSeconds) else liveness.label
    StatusPill(text, tone, modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite }, live = live)
}

/** Determinate / indeterminate precision linear progress bar with subtle specular track shimmer. */
@Composable
fun MsProgress(
    progress: Float?,
    modifier: Modifier = Modifier,
    paused: Boolean = false,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    val mc = Ms.colors
    val reduced = Ms.reducedMotion
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val desc = if (progress != null) "${(progress * 100).toInt()}%" else "Loading"
    val mod = modifier.fillMaxWidth().height(8.dp).clip(CircleShape).semantics { contentDescription = desc }
    if (progress == null) {
        LinearProgressIndicator(
            modifier = mod,
            color = color,
            trackColor = track,
        )
    } else {
        val clamped = progress.coerceIn(0f, 1f)
        val animated by if (reduced) remember(clamped) { mutableFloatStateOf(clamped) }
        else animateFloatAsState(clamped, spring(stiffness = Spring.StiffnessLow), label = "ms_prog")
        val barBrush = if (paused || reduced) SolidColor(color)
        else Brush.horizontalGradient(listOf(mc.ctaGradientStart, color, mc.ctaGradientEnd))
        Box(mod.background(track)) {
            Box(
                Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(animated)
                    .clip(CircleShape)
                    .background(barBrush),
            )
        }
    }
}

/** Precision circular gauge used as the hero focal element on Home, Setup, and Job Detail. */
@Composable
fun MsRingProgress(
    progress: Float?,
    size: Dp = 104.dp,
    strokeWidth: Dp = 8.dp,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    centerContent: @Composable BoxScope.() -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    val mc = Ms.colors
    val reduced = Ms.reducedMotion
    val clamped = progress?.coerceIn(0f, 1f) ?: 0.25f
    val sweep by if (reduced) remember(clamped) { mutableFloatStateOf(clamped * 360f) }
    else animateFloatAsState(clamped * 360f, spring(stiffness = Spring.StiffnessVeryLow), label = "ring_sweep")

    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val strokePx = strokeWidth.toPx()
            val inset = strokePx / 2f
            val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
            val tl = Offset(inset, inset)
            // Soft outer glow halo under progress arc (single cheap pass, no blur)
            if (progress != null && sweep > 2f) {
                drawArc(
                    color = color.copy(alpha = if (mc.isDark) 0.20f else 0.12f),
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = tl,
                    size = arcSize,
                    style = Stroke(width = strokePx * 1.9f, cap = StrokeCap.Round),
                )
            }
            // Machined track
            drawArc(
                color = trackColor,
                startAngle = 0f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = tl,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
            // Active sweep arc: seamless linear gradient for brand primary, pure solid hue for semantic states
            val arcBrush = if (color == cs.primary) {
                Brush.linearGradient(
                    colors = listOf(mc.ctaGradientStart, mc.ctaGradientEnd),
                    start = Offset(0f, 0f),
                    end = Offset(this.size.width, this.size.height),
                )
            } else {
                SolidColor(color)
            }
            drawArc(
                brush = arcBrush,
                startAngle = -90f,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = tl,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
        }
        centerContent()
    }
}

@Composable
fun MsLoading(modifier: Modifier = Modifier, size: Dp = 44.dp) =
    LoadingIndicator(modifier.size(size), color = MaterialTheme.colorScheme.primary)

@Composable
fun Skeleton(modifier: Modifier = Modifier, shape: Shape = MaterialTheme.shapes.small) {
    val brush = rememberShimmerBrush(active = true)
    Box(modifier.clip(shape).background(brush))
}

@Composable
fun SkeletonCard(modifier: Modifier = Modifier, lines: Int = 2) {
    MsCard(modifier) {
        Skeleton(Modifier.fillMaxWidth(0.45f).height(16.dp))
        repeat(lines) { i ->
            Skeleton(Modifier.fillMaxWidth(if (i == lines - 1) 0.68f else 0.94f).height(12.dp))
        }
    }
}

/** Empty / error / offline state block with custom Compose geometric illustration. */
@Composable
fun StateBlock(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    tone: Tone = Tone.Neutral,
    illustration: IllustrationKind? = null,
    primary: Pair<String, () -> Unit>? = null,
    secondary: Pair<String, () -> Unit>? = null,
    loadingPrimary: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val accent = when (tone) {
        Tone.Neutral -> cs.primary
        else -> toneAccent(tone)
    }
    Column(
        modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (illustration != null) {
            MsIllustration(illustration, size = 96.dp, accent = accent)
        } else {
            val (bg, fg) = toneColors(tone)
            Box(
                Modifier
                    .size(68.dp)
                    .clip(CircleShape)
                    .background(bg)
                    .border(1.dp, accent.copy(alpha = 0.25f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, null, Modifier.size(30.dp), tint = fg) }
        }
        Text(
            title,
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            color = cs.onSurface,
        )
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(4.dp))
        primary?.let { (label, go) ->
            MsButton(label, go, Modifier.fillMaxWidth(), large = true, loading = loadingPrimary)
        }
        secondary?.let { (label, go) ->
            MsButton(label, go, Modifier.fillMaxWidth(), style = BtnStyle.Tonal)
        }
    }
}

/** Precision vertical-rail stepper row for Setup timeline. */
@Composable
fun StepperRow(
    title: String,
    state: String,
    subtitle: String?,
    percent: Int?,
    modifier: Modifier = Modifier,
    error: Boolean = false,
    sub: @Composable (ColumnScope.() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme; val mc = Ms.colors
    val running = state == "running"
    val done = state == "done"
    val failed = state == "failed" || error
    val container = when {
        failed -> cs.errorContainer.copy(alpha = if (mc.isDark) 0.45f else 0.72f)
        running -> cs.surfaceContainerHigh
        else -> cs.surfaceContainer
    }
    val borderColor = when {
        failed -> cs.error.copy(alpha = 0.45f)
        running -> cs.primary.copy(alpha = 0.42f)
        done -> mc.success.copy(alpha = 0.25f)
        else -> mc.cardBorder
    }
    MsCard(modifier, container = container, padding = 16.dp, cornerRadius = 18.dp, borderColor = borderColor) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            done -> mc.successContainer
                            failed -> cs.errorContainer
                            running -> cs.primaryContainer
                            else -> cs.surfaceContainerHighest
                        },
                    )
                    .border(
                        1.dp,
                        when {
                            done -> mc.success.copy(alpha = 0.35f)
                            failed -> cs.error.copy(alpha = 0.40f)
                            running -> cs.primary.copy(alpha = 0.45f)
                            else -> mc.cardBorder
                        },
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    done -> Icon(Icons.Rounded.CheckCircle, null, Modifier.size(18.dp), tint = mc.success)
                    failed -> Icon(MsIcons.Error, null, Modifier.size(18.dp), tint = cs.error)
                    running -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = cs.primary)
                    else -> Box(Modifier.size(8.dp).clip(CircleShape).background(cs.outline))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, color = cs.onSurface)
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (failed) cs.onErrorContainer else cs.onSurfaceVariant,
                    )
                }
            }
            if (percent != null && (running || done)) {
                Text(
                    "$percent%",
                    style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                    color = if (done) mc.success else cs.primary,
                )
            }
        }
        if (running) MsProgress(percent?.let { it / 100f }, Modifier.padding(top = 2.dp))
        sub?.let { it() }
    }
}

/** Machined metric tile with micro-caps label and bold tabular value. */
@Composable
fun StatTile(
    icon: ImageVector,
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    container: Color = MaterialTheme.colorScheme.surfaceContainer,
) {
    val cs = MaterialTheme.colorScheme
    val mc = Ms.colors
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(container)
            .border(1.dp, mc.cardBorder, RoundedCornerShape(16.dp))
            .topSpecularEdge(mc.cardHighlight, 16.dp)
            .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, null, Modifier.size(13.dp), tint = cs.primary)
            Text(
                label.uppercase(),
                style = MsEyebrow,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            value,
            style = MaterialTheme.typography.titleMedium.copy(
                fontFeatureSettings = "tnum",
                textDirection = TextDirection.Ltr,
            ),
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun FieldCard(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    leading: ImageVector? = null,
    error: String? = null,
    singleLine: Boolean = true,
    enabled: Boolean = true,
    mono: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Uri,
    trailing: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            enabled = enabled,
            label = { Text(label) },
            placeholder = placeholder?.let { { Text(it, color = cs.onSurfaceVariant.copy(alpha = 0.7f)) } },
            leadingIcon = leading?.let { { Icon(it, null, Modifier.size(20.dp)) } },
            trailingIcon = trailing ?: if (value.isNotEmpty() && enabled) {
                { MsIconButton(Icons.Rounded.Close, "Clear", { onValueChange("") }) }
            } else null,
            isError = error != null,
            singleLine = singleLine,
            shape = RoundedCornerShape(16.dp),
            textStyle = if (mono) MsMono else MaterialTheme.typography.bodyLarge,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = cs.surfaceContainerLow,
                unfocusedContainerColor = cs.surfaceContainerLow,
                focusedBorderColor = cs.primary,
                unfocusedBorderColor = Ms.colors.cardBorder,
                errorBorderColor = cs.error,
            ),
        )
        if (error != null) {
            Text(
                error,
                Modifier.padding(start = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodySmall,
                color = cs.error,
            )
        }
    }
}

/** Monospace code/URL chip on console-ink surface with subtle border & copy button. */
@Composable
fun CodeChip(text: String, onCopy: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val mc = Ms.colors
    val shown = if (text.length > 26) "${text.take(12)}…${text.takeLast(8)}" else text
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(mc.consoleBg)
            .border(1.dp, mc.heroBorder, RoundedCornerShape(14.dp))
            .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(shown, Modifier.weight(1f), style = MsMono, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        MsIconButton(MsIcons.ContentCopy, stringResource(R.string.a11y_copy), onCopy, tint = cs.primary)
    }
}

@Composable
fun SettingGroup(
    title: String,
    modifier: Modifier = Modifier,
    initiallyOpen: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    var open by remember { mutableStateOf(initiallyOpen) }
    val h = rememberHaptics()
    val rot by animateFloatAsState(
        targetValue = if (open) 180f else 0f,
        animationSpec = if (Ms.reducedMotion) tween(0) else spring(stiffness = Spring.StiffnessMediumLow),
        label = "chev",
    )
    MsCard(modifier, padding = 0.dp) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable { h(HapticFeedbackType.ContextClick); open = !open }
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
            Icon(
                Icons.Rounded.KeyboardArrowDown,
                stringResource(if (open) R.string.a11y_collapse else R.string.a11y_expand),
                Modifier.rotate(rot),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        AnimatedVisibility(open) {
            Column {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                Column(
                    Modifier.padding(start = 20.dp, end = 20.dp, bottom = 18.dp, top = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content,
                )
            }
        }
    }
}

@Composable
fun InfoRow(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Rounded.Info,
    tone: Tone = Tone.Info,
) {
    val (bg, fg) = toneColors(tone)
    val accent = toneAccent(tone)
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(bg.copy(alpha = if (Ms.colors.isDark) 0.72f else 0.90f))
            .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = accent)
        Text(text, style = MaterialTheme.typography.bodySmall, color = fg, modifier = Modifier.weight(1f))
    }
}

/** UI state for the persistent top-right network health indicator. */
@Immutable
data class ConnectionHealthUi(
    val state: LinkState,
    val sinceUpdateS: Long,
    val rttMs: Long?,
    val provider: String,
    val uptimeS: Long?,
    val reconnecting: Boolean = false,
    val onReconnect: () -> Unit = {},
)

val LocalConnectionHealth = compositionLocalOf<ConnectionHealthUi?> { null }

@Composable
fun ConnectionHealthBadge(
    health: ConnectionHealthUi,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val mc = Ms.colors; val cs = MaterialTheme.colorScheme
    val (labelRes, dotColor, containerBg) = when (health.state) {
        LinkState.Live -> Triple(R.string.link_live, mc.success, mc.successContainer.copy(alpha = if (mc.isDark) 0.65f else 0.90f))
        LinkState.Slow -> Triple(R.string.link_slow, mc.warning, mc.warningContainer.copy(alpha = if (mc.isDark) 0.65f else 0.90f))
        LinkState.NoSignal -> Triple(R.string.link_no_signal, cs.error, cs.errorContainer.copy(alpha = if (mc.isDark) 0.65f else 0.90f))
    }
    val label = stringResource(labelRes)
    val spoken = stringResource(R.string.link_a11y, label)
    Row(
        modifier = modifier
            .padding(end = 8.dp)
            .sizeIn(minHeight = 40.dp)
            .clip(CircleShape)
            .background(containerBg)
            .border(1.dp, dotColor.copy(alpha = 0.30f), CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = spoken
                liveRegion = LiveRegionMode.Polite
            }
            .testTag("conn_health_badge")
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        LivePulseDot(color = dotColor, active = health.state == LinkState.Live, size = 6.dp)
        Text(label, style = MaterialTheme.typography.labelSmall, color = cs.onSurface, maxLines = 1)
    }
}

@Composable
fun ConnectionHealthSheet(health: ConnectionHealthUi, onDismiss: () -> Unit) {
    val statusText = when (health.state) {
        LinkState.Live -> stringResource(R.string.link_live)
        LinkState.Slow -> stringResource(R.string.link_slow)
        LinkState.NoSignal -> stringResource(R.string.link_no_signal)
    }
    val tone = when (health.state) {
        LinkState.Live -> Tone.Success
        LinkState.Slow -> Tone.Warning
        LinkState.NoSignal -> Tone.Error
    }
    val lastUpdated = if (health.sinceUpdateS <= 1L) stringResource(R.string.link_just_now)
        else stringResource(R.string.link_seconds_ago, health.sinceUpdateS)
    MsSheet(onDismiss, stringResource(R.string.link_panel_title)) {
        Column(Modifier.fillMaxWidth().testTag("conn_health_sheet"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            HealthDetailRow(stringResource(R.string.link_status_label)) {
                StatusPill(statusText, tone, live = health.state == LinkState.Live)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            HealthDetailRow(stringResource(R.string.link_last_update)) {
                Text(lastUpdated, style = MsMono)
            }
            HealthDetailRow(stringResource(R.string.link_rtt)) {
                Text(
                    health.rttMs?.let { stringResource(R.string.link_rtt_ms, it) } ?: stringResource(R.string.link_rtt_na),
                    style = MsMono,
                )
            }
            HealthDetailRow(stringResource(R.string.link_provider)) {
                Text(health.provider, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            }
            HealthDetailRow(stringResource(R.string.link_uptime)) {
                Text(health.uptimeS?.let(::formatDurationShort) ?: "–", style = MsMono)
            }
            if (health.state == LinkState.NoSignal) {
                Spacer(Modifier.height(4.dp))
                MsButton(
                    text = stringResource(R.string.reconnect),
                    onClick = { onDismiss(); health.onReconnect() },
                    modifier = Modifier.fillMaxWidth().testTag("conn_health_reconnect"),
                    large = true,
                    loading = health.reconnecting,
                    loadingText = stringResource(R.string.link_reconnecting),
                )
            }
        }
    }
}

@Composable
private fun HealthDetailRow(label: String, value: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        value()
    }
}

@Composable
fun AppTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val link = LocalConnectionHealth.current
    var showLinkSheet by remember { mutableStateOf(false) }
    Column(modifier) {
        TopAppBar(
            title = {
                Column {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle != null) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            },
            navigationIcon = {
                if (onBack != null) MsIconButton(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.a11y_back), onBack)
            },
            actions = {
                actions()
                if (link != null) ConnectionHealthBadge(link, { showLinkSheet = true })
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
            ),
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (Ms.colors.isDark) 0.45f else 0.55f))
    }
    if (showLinkSheet && link != null) {
        ConnectionHealthSheet(link) { showLinkSheet = false }
    }
}

@Composable
fun MsSheet(
    onDismiss: () -> Unit,
    title: String,
    body: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val mc = Ms.colors
    ModalBottomSheet(
        onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 12.dp, bottom = 8.dp)
                    .width(38.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)),
            )
        },
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .topSpecularEdge(mc.cardHighlight, 28.dp)
                .padding(start = 24.dp, end = 24.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            if (body != null) Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Composable
fun MsDialog(
    onDismiss: () -> Unit,
    title: String,
    body: String,
    confirmText: String,
    onConfirm: () -> Unit,
    dismissText: String = stringResource(R.string.preset_cancel),
    danger: Boolean = false,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = { Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) },
        confirmButton = {
            MsButton(confirmText, { onDismiss(); onConfirm() }, danger = danger)
        },
        dismissButton = {
            MsButton(dismissText, onDismiss, style = BtnStyle.Text)
        },
    )
}

@Composable
fun NumberedStep(n: Int, text: String, compact: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    val circle = if (compact) 22.dp else 28.dp
    Row(
        horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(circle)
                .clip(CircleShape)
                .background(cs.primaryContainer)
                .border(1.dp, cs.primary.copy(alpha = 0.42f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text("$n", color = cs.onPrimaryContainer, style = MaterialTheme.typography.labelSmall)
        }
        Text(
            text,
            style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
        )
    }
}

/** Connected segmented choice (Dark / Light / System, Docked / Floating). */
@Composable
fun MsSegmented(
    options: List<String>,
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val mc = Ms.colors
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
        options.forEachIndexed { i, o ->
            SegmentedButton(
                selected = selected == o,
                onClick = { onSelect(o) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                modifier = Modifier.heightIn(min = 48.dp),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = cs.primaryContainer,
                    activeContentColor = cs.onPrimaryContainer,
                    activeBorderColor = cs.primary.copy(alpha = 0.45f),
                    inactiveContainerColor = cs.surfaceContainerLow,
                    inactiveContentColor = cs.onSurfaceVariant,
                    inactiveBorderColor = mc.cardBorder,
                ),
            ) {
                Text(o, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Brand mark inspired directly by branding/icon-main.png: deep ink obsidian plate + sapphire glow + silver M. */
@Composable
fun BrandMark(size: Int = 44, modifier: Modifier = Modifier) {
    val mc = Ms.colors
    val radius = (size * 0.28f).dp
    val shape = RoundedCornerShape(radius)
    Box(
        modifier
            .size(size.dp)
            .clip(shape)
            .drawBehind {
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(mc.brandPlateStart, mc.brandPlateEnd),
                        start = Offset(0f, 0f),
                        end = Offset(this.size.width, this.size.height),
                    ),
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(Color(0xFF2B7BFF).copy(alpha = 0.42f), Color.Transparent),
                        center = Offset(this.size.width * 0.72f, this.size.height * 0.28f),
                        radius = this.size.maxDimension * 0.68f,
                    ),
                    radius = this.size.maxDimension * 0.68f,
                    center = Offset(this.size.width * 0.72f, this.size.height * 0.28f),
                )
            }
            .border(1.dp, mc.heroBorder, shape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            MsIcons.Brand,
            contentDescription = null,
            modifier = Modifier.size((size * 0.66f).dp),
            tint = mc.brandSilver,
        )
    }
}
