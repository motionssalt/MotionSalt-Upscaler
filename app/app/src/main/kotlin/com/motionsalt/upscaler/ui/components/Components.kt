@file:OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalMaterial3Api::class)

package com.motionsalt.upscaler.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import com.motionsalt.upscaler.R
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.motionsalt.core.LinkState
import com.motionsalt.core.Liveness
import com.motionsalt.core.formatDurationShort
import com.motionsalt.upscaler.ui.theme.Ms
import com.motionsalt.upscaler.ui.theme.MsMono

enum class Tone { Neutral, Success, Warning, Error, Info }
enum class BtnStyle { Filled, Tonal, Outlined, Text }

@Composable
fun rememberHaptics(): (HapticFeedbackType) -> Unit {
    val h = LocalHapticFeedback.current
    return remember(h) { { type -> try { h.performHapticFeedback(type) } catch (_: Throwable) {} } }
}

/** Button with an instant loading state: spinner replaces the icon, label becomes the progressive verb, taps are ignored. */
@Composable
fun MsButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, style: BtnStyle = BtnStyle.Filled, icon: ImageVector? = null,
    loading: Boolean = false, loadingText: String? = null, enabled: Boolean = true, large: Boolean = false, danger: Boolean = false,
) {
    val active = enabled && !loading
    val label = if (loading && loadingText != null) loadingText else text
    val size = if (large) Modifier.heightIn(min = 56.dp) else Modifier.heightIn(min = 48.dp)
    val content: @Composable RowScope.() -> Unit = {
        if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = LocalContentColor.current)
        else if (icon != null) Icon(icon, null, Modifier.size(20.dp))
        if (loading || icon != null) Spacer(Modifier.width(8.dp))
        Text(label, style = if (large) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge, maxLines = 2)
    }
    val loadingLabel = stringResource(R.string.a11y_loading)
    val mod = modifier.then(size).semantics { if (loading) stateDescription = loadingLabel }
    val pad = PaddingValues(horizontal = if (large) 28.dp else 20.dp, vertical = 8.dp)
    when (style) {
        BtnStyle.Filled -> Button(onClick, mod, active, contentPadding = pad,
            colors = if (danger) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError) else ButtonDefaults.buttonColors(), content = content)
        BtnStyle.Tonal -> FilledTonalButton(onClick, mod, active, contentPadding = pad,
            colors = if (danger) ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer) else ButtonDefaults.filledTonalButtonColors(), content = content)
        BtnStyle.Outlined -> OutlinedButton(onClick, mod, active, contentPadding = pad, content = content)
        BtnStyle.Text -> TextButton(onClick, mod, active, contentPadding = pad, content = content)
    }
}

@Composable
fun MsIconButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    IconButton(onClick, modifier.size(48.dp), enabled) { Icon(icon, label) }
}

@Composable
fun MsCard(
    modifier: Modifier = Modifier, container: Color = MaterialTheme.colorScheme.surfaceContainer, shape: Shape = MaterialTheme.shapes.large,
    onClick: (() -> Unit)? = null, padding: Dp = 20.dp, content: @Composable ColumnScope.() -> Unit,
) {
    val inner: @Composable () -> Unit = { Column(Modifier.fillMaxWidth().padding(padding), verticalArrangement = Arrangement.spacedBy(12.dp), content = content) }
    if (onClick != null) Surface(onClick, modifier, shape = shape, color = container, content = inner)
    else Surface(modifier, shape = shape, color = container, content = inner)
}

@Composable
fun HeroCard(modifier: Modifier = Modifier, container: Color = MaterialTheme.colorScheme.primaryContainer, content: @Composable ColumnScope.() -> Unit) =
    MsCard(modifier, container, MaterialTheme.shapes.extraLarge, null, 24.dp, content)

@Composable
fun CardTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)

@Composable
fun StatusPill(label: String, tone: Tone, icon: ImageVector? = null, modifier: Modifier = Modifier) {
    val (bg, fg) = when (tone) {
        Tone.Success -> Ms.colors.successContainer to Ms.colors.onSuccessContainer
        Tone.Warning -> Ms.colors.warningContainer to Ms.colors.onWarningContainer
        Tone.Error -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        Tone.Info -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        Tone.Neutral -> MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurfaceVariant
    }
    val glyph = icon ?: when (tone) { Tone.Success -> Icons.Rounded.CheckCircle; Tone.Warning -> Icons.Rounded.Warning; Tone.Error -> MsIcons.Error; Tone.Info -> Icons.Rounded.Info; Tone.Neutral -> Icons.Rounded.Refresh }
    val statusLabel = stringResource(R.string.a11y_status, label)
    Row(modifier.clip(CircleShape).background(bg).padding(horizontal = 10.dp, vertical = 4.dp).semantics(mergeDescendants = true) { contentDescription = statusLabel },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(glyph, null, Modifier.size(16.dp), tint = fg)
        Text(label, color = fg, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
fun LivenessChip(liveness: Liveness, quietSeconds: Int? = null, modifier: Modifier = Modifier) {
    val tone = when (liveness) { Liveness.Live -> Tone.Success; Liveness.Quiet -> Tone.Info; Liveness.Stalled -> Tone.Warning; Liveness.Offline -> Tone.Error; Liveness.Idle -> Tone.Neutral }
    val text = if (liveness == Liveness.Quiet && quietSeconds != null) stringResource(R.string.a11y_quiet, quietSeconds) else liveness.label
    StatusPill(text, tone, modifier = modifier)
}

/** Determinate when [progress] is given, indeterminate otherwise. Paused or failed flattens the wave. */
@Composable
fun MsProgress(progress: Float?, modifier: Modifier = Modifier, paused: Boolean = false, color: Color = MaterialTheme.colorScheme.primary) {
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val flat = paused
    if (progress == null) LinearWavyProgressIndicator(modifier = modifier.fillMaxWidth(), color = color, trackColor = track, amplitude = if (flat) 0f else 1f)
    else LinearWavyProgressIndicator(progress = { progress.coerceIn(0f, 1f) }, modifier = modifier.fillMaxWidth(), color = color, trackColor = track, amplitude = { if (flat) 0f else 1f })
}

@Composable
fun MsLoading(modifier: Modifier = Modifier, size: Dp = 48.dp) = LoadingIndicator(modifier.size(size))

@Composable
fun Skeleton(modifier: Modifier = Modifier, shape: Shape = MaterialTheme.shapes.small) {
    val t = rememberInfiniteTransition(label = "shimmer")
    val x by t.animateFloat(-1f, 2f, infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart), label = "x")
    val base = MaterialTheme.colorScheme.surfaceContainerHighest; val hi = MaterialTheme.colorScheme.surfaceBright
    Box(modifier.clip(shape).background(Brush.horizontalGradient(listOf(base, hi, base), startX = x * 600f, endX = x * 600f + 600f)))
}

@Composable
fun SkeletonCard(modifier: Modifier = Modifier, lines: Int = 2) {
    MsCard(modifier) {
        Skeleton(Modifier.fillMaxWidth(0.5f).height(18.dp))
        repeat(lines) { Skeleton(Modifier.fillMaxWidth(if (it == lines - 1) 0.7f else 1f).height(14.dp)) }
    }
}

@Composable
fun StateBlock(icon: ImageVector, title: String, message: String, modifier: Modifier = Modifier, tone: Tone = Tone.Neutral,
               primary: Pair<String, () -> Unit>? = null, secondary: Pair<String, () -> Unit>? = null, loadingPrimary: Boolean = false) {
    val tint = when (tone) { Tone.Error -> MaterialTheme.colorScheme.error; Tone.Warning -> Ms.colors.warning; Tone.Success -> Ms.colors.success; else -> MaterialTheme.colorScheme.primary }
    Column(modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(80.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHigh), contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(40.dp), tint = tint) }
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (primary != null) MsButton(primary.first, primary.second, loading = loadingPrimary, large = true)
        if (secondary != null) MsButton(secondary.first, secondary.second, style = BtnStyle.Text)
    }
}

@Composable
fun StepperRow(title: String, state: String, subtitle: String?, percent: Int?, modifier: Modifier = Modifier, error: Boolean = false, sub: @Composable (ColumnScope.() -> Unit)? = null) {
    var open by remember { mutableStateOf(false) }
    val container = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainer
    val onC = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
    Surface(onClick = { if (sub != null) open = !open }, modifier = modifier.fillMaxWidth().animateContentSize(), enabled = sub != null, shape = MaterialTheme.shapes.large, color = container, contentColor = onC) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
                    when (state) {
                        "done", "skipped" -> Icon(Icons.Rounded.CheckCircle, stringResource(R.string.sub_done), tint = Ms.colors.success)
                        "failed" -> Icon(MsIcons.Error, stringResource(R.string.sub_failed), tint = MaterialTheme.colorScheme.error)
                        "running" -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 3.dp)
                        else -> Box(Modifier.size(18.dp).border(2.dp, MaterialTheme.colorScheme.outline, CircleShape))
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!subtitle.isNullOrBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = if (error) onC else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (percent != null && state == "running") Text("$percent%", style = MaterialTheme.typography.labelLarge)
                if (sub != null) Icon(Icons.Rounded.KeyboardArrowDown, stringResource(if (open) R.string.a11y_collapse else R.string.a11y_expand), Modifier.rotate(if (open) 180f else 0f))
            }
            if (state == "running" && percent != null) MsProgress(percent / 100f)
            AnimatedVisibility(open && sub != null) { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { sub?.invoke(this) } }
        }
    }
}

@Composable
fun StatTile(icon: ImageVector, value: String, label: String, modifier: Modifier = Modifier) {
    Surface(modifier.semantics(mergeDescendants = true) {}, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
            Text(value, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}

@Composable
fun FieldCard(
    value: String, onValueChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, placeholder: String? = null, leading: ImageVector? = null,
    trailing: @Composable (() -> Unit)? = null, error: String? = null, singleLine: Boolean = true, enabled: Boolean = true, mono: Boolean = false, keyboard: KeyboardType = KeyboardType.Uri,
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value, onValueChange, Modifier.fillMaxWidth(), enabled = enabled, singleLine = singleLine, isError = error != null,
            label = { Text(label) }, placeholder = placeholder?.let { { Text(it) } }, shape = MaterialTheme.shapes.medium,
            leadingIcon = leading?.let { { Icon(it, null) } }, trailingIcon = trailing, textStyle = if (mono) MsMono else MaterialTheme.typography.bodyLarge,
            keyboardOptions = KeyboardOptions(keyboardType = keyboard),
        )
        if (error != null) Row(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(MsIcons.Error, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.error)
            Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

/** Middle-ellipsised monospace text with a copy button (connection code, temp link). */
@Composable
fun CodeChip(text: String, onCopy: () -> Unit, modifier: Modifier = Modifier) {
    val shown = if (text.length > 36) text.take(18) + "…" + text.takeLast(12) else text
    Row(modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(shown, Modifier.weight(1f), style = MsMono, maxLines = 1)
        MsIconButton(MsIcons.ContentCopy, stringResource(R.string.a11y_copy), onCopy)
    }
}

@Composable
fun SettingGroup(title: String, modifier: Modifier = Modifier, initiallyOpen: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(initiallyOpen) }
    Surface(modifier.fillMaxWidth().animateContentSize(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { open = !open }.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                Icon(Icons.Rounded.KeyboardArrowDown, stringResource(if (open) R.string.a11y_collapse_item else R.string.a11y_expand_item, title), Modifier.rotate(if (open) 180f else 0f))
            }
            if (open) Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 20.dp), verticalArrangement = Arrangement.spacedBy(16.dp), content = content)
        }
    }
}

@Composable
fun InfoRow(text: String, modifier: Modifier = Modifier, icon: ImageVector = Icons.Rounded.Info, tone: Tone = Tone.Info) {
    val (bg, fg) = when (tone) {
        Tone.Warning -> Ms.colors.warningContainer to Ms.colors.onWarningContainer
        Tone.Error -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
    }
    Row(modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(bg).padding(14.dp).semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, null, Modifier.size(20.dp), tint = fg)
        Text(text, color = fg, style = MaterialTheme.typography.bodyMedium)
    }
}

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
fun ConnectionHealthBadge(health: ConnectionHealthUi, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val (bg, fg, glyph, label) = when (health.state) {
        LinkState.Live -> listOf(Ms.colors.successContainer, Ms.colors.onSuccessContainer, MsIcons.Wifi, stringResource(R.string.link_live))
        LinkState.Slow -> listOf(Ms.colors.warningContainer, Ms.colors.onWarningContainer, Icons.Rounded.Warning, stringResource(R.string.link_slow))
        LinkState.NoSignal -> listOf(MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer, MsIcons.CloudOff, stringResource(R.string.link_no_signal))
    }
    @Suppress("UNCHECKED_CAST")
    val bgColor = bg as Color
    val fgColor = fg as Color
    val icon = glyph as ImageVector
    val text = label as String
    val desc = stringResource(R.string.link_a11y, text)
    Box(
        modifier
            .defaultMinSize(minHeight = 48.dp)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp)
            .testTag("conn_health_badge")
            .semantics(mergeDescendants = true) { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.clip(CircleShape).background(bgColor).padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, null, Modifier.size(14.dp), tint = fgColor)
            Text(text, color = fgColor, style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
        }
    }
}

@Composable
fun ConnectionHealthSheet(health: ConnectionHealthUi, onDismiss: () -> Unit) {
    val (label, tone, icon) = when (health.state) {
        LinkState.Live -> Triple(stringResource(R.string.link_live), Tone.Success, MsIcons.Wifi)
        LinkState.Slow -> Triple(stringResource(R.string.link_slow), Tone.Warning, Icons.Rounded.Warning)
        LinkState.NoSignal -> Triple(stringResource(R.string.link_no_signal), Tone.Error, MsIcons.CloudOff)
    }
    MsSheet(onDismiss, stringResource(R.string.link_panel_title)) {
        Column(Modifier.fillMaxWidth().testTag("conn_health_sheet"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            HealthDetailRow(stringResource(R.string.link_status_label)) {
                StatusPill(label, tone, icon)
            }
            HealthDetailRow(stringResource(R.string.link_last_update)) {
                val msg = if (health.sinceUpdateS <= 1L) stringResource(R.string.link_just_now)
                else stringResource(R.string.link_seconds_ago, health.sinceUpdateS)
                Text(msg, style = MaterialTheme.typography.bodyMedium)
            }
            HealthDetailRow(stringResource(R.string.link_rtt)) {
                Text(
                    health.rttMs?.let { stringResource(R.string.link_rtt_ms, it) } ?: stringResource(R.string.link_rtt_na),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            HealthDetailRow(stringResource(R.string.link_provider)) {
                Text(health.provider, style = MaterialTheme.typography.bodyMedium)
            }
            HealthDetailRow(stringResource(R.string.link_uptime)) {
                Text(health.uptimeS?.let(::formatDurationShort) ?: "–", style = MaterialTheme.typography.bodyMedium)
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
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        value()
    }
}

@Composable
fun AppTopBar(title: String, modifier: Modifier = Modifier, subtitle: String? = null, onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) {
    val link = LocalConnectionHealth.current
    var showLinkSheet by remember { mutableStateOf(false) }
    TopAppBar(
        title = { Column { Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis); if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) } },
        modifier = modifier, navigationIcon = { if (onBack != null) MsIconButton(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.a11y_back), onBack) },
        actions = {
            actions()
            if (link != null) ConnectionHealthBadge(link, { showLinkSheet = true })
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
    )
    if (showLinkSheet && link != null) {
        ConnectionHealthSheet(link) { showLinkSheet = false }
    }
}

@Composable
fun MsSheet(onDismiss: () -> Unit, title: String, body: String? = null, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismiss, shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp), containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            if (body != null) Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Composable
fun NumberedStep(n: Int, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
            Text("$n", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelLarge)
        }
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Connected segmented choice (Dark / Light / System). */
@Composable
fun MsSegmented(options: List<String>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
        options.forEachIndexed { i, o ->
            SegmentedButton(selected == o, { onSelect(o) }, SegmentedButtonDefaults.itemShape(i, options.size), Modifier.heightIn(min = 48.dp)) { Text(o) }
        }
    }
}

@Composable
fun BrandMark(size: Int = 40, modifier: Modifier = Modifier) {
    Box(modifier.size(size.dp).clip(RoundedCornerShape((size * 0.3f).dp)).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Icon(MsIcons.Brand, null, Modifier.size((size * 0.62f).dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}
