@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.motionsalt.upscaler.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.motionsalt.core.Capabilities
import com.motionsalt.core.Control
import com.motionsalt.core.PresetImportResult
import com.motionsalt.core.PreviewState
import com.motionsalt.core.Settings
import com.motionsalt.core.Source
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.data.Loadable
import com.motionsalt.upscaler.data.PresetStorage
import com.motionsalt.upscaler.data.Workspace
import com.motionsalt.upscaler.data.WorkState
import com.motionsalt.upscaler.ui.components.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Everything the screen needs, as plain values and lambdas, so tests can drive it with a fake state. */
class NewJobActions(
    val onUrl: (String) -> Unit, val onLoad: () -> Unit, val onClearSource: () -> Unit, val onFrame: (Double) -> Unit,
    val onPreview: () -> Unit, val onClosePreview: () -> Unit, val onParam: (String, Any) -> Unit, val onResetParams: () -> Unit,
    val onRetryCaps: () -> Unit, val onSavePreset: (String) -> Unit, val onApplyPreset: (String) -> Unit, val onRenamePreset: (String, String) -> Unit,
    val onDeletePreset: (String) -> Unit, val onStart: () -> Unit, val onOpenSetup: () -> Unit,
    val onUploadUri: (Uri) -> Unit = {},
    val onOpenColabBrowser: () -> Unit = {},
    val onLoadColabFiles: () -> Unit = {},
    val onPickColabFile: (String) -> Unit = {},
    val onDeleteColabFile: (String) -> Unit = {},
    val onImportPresetUri: (Uri) -> Unit = {},
    val onExportPresetJson: (name: String, savedPresetName: String?) -> String = { n, _ -> "{}" },
)

@Composable
fun NewJobScreen(w: WorkState, setupDone: Boolean, a: NewJobActions) {
    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        AppTopBar(stringResource(R.string.job_title))
        CenteredColumn {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                SourceCard(w, a)
                if (w.sourceReady) FrameCard(w, a)
                PresetsCard(w, a)
                SettingsCard(w, a)
                StartBar(w, setupDone, a)
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun SourceCard(w: WorkState, a: NewJobActions) {
    val ctx = LocalContext.current
    val caps = (w.caps as? Loadable.Ready)?.value
    val supportsUpload = caps?.uploadSupported == true
    val supportsFolder = caps?.localFilesSupported == true
    var showFolderSheet by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) a.onUploadUri(uri)
    }

    MsCard {
        CardTitle(stringResource(R.string.job_source_title))
        FieldCard(
            w.url, a.onUrl, stringResource(R.string.job_link_label), Modifier.testTag("link_field"), placeholder = stringResource(R.string.job_link_hint),
            leading = com.motionsalt.upscaler.ui.components.MsIcons.Link, error = w.sourceError, enabled = !w.sourceBusy,
            trailing = { MsIconButton(MsIcons.ContentPaste, stringResource(R.string.job_paste), { clipboardText(ctx).trim().takeIf { it.isNotEmpty() }?.let(a.onUrl) }, enabled = !w.sourceBusy) },
        )
        val s = w.source
        if (s == null && !w.sourceBusy) Text(stringResource(R.string.job_link_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (w.sourceBusy || s != null) SourceStatus(w, s, w.sourceBusy)
        if (w.uploadTooLarge) {
            Column(
                modifier = Modifier.fillMaxWidth().testTag("upload_too_large_notice"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                InfoRow(stringResource(R.string.job_upload_too_large), icon = MsIcons.Error, tone = Tone.Warning)
                MsButton(
                    stringResource(R.string.job_open_colab_browser),
                    a.onOpenColabBrowser,
                    Modifier.fillMaxWidth().testTag("open_colab_for_upload_btn"),
                    style = BtnStyle.Tonal,
                    icon = MsIcons.OpenInNew,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MsButton(stringResource(R.string.job_load), a.onLoad, Modifier.weight(1f).testTag("load_source"), icon = MsIcons.ArrowDownward, loading = w.sourceBusy && !w.uploading, loadingText = stringResource(R.string.job_loading), enabled = w.url.isNotBlank() && !w.sourceBusy)
            if (w.sourceBusy) MsButton(stringResource(R.string.job_cancel_source), a.onClearSource, style = BtnStyle.Text)
            else if (s != null) MsButton(stringResource(R.string.job_change_source), a.onClearSource, style = BtnStyle.Text)
        }
        if ((supportsUpload || supportsFolder) && !w.sourceBusy) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            Text(stringResource(R.string.job_direct_input_title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (supportsUpload) {
                    MsButton(
                        stringResource(R.string.job_upload_video),
                        { picker.launch(arrayOf("video/*", "image/*")) },
                        Modifier.weight(1f).testTag("upload_video_btn"),
                        style = BtnStyle.Tonal,
                        icon = MsIcons.Upload,
                    )
                }
                if (supportsFolder) {
                    MsButton(
                        stringResource(R.string.job_colab_folder),
                        { showFolderSheet = true; a.onLoadColabFiles() },
                        Modifier.weight(1f).testTag("pick_colab_folder_btn"),
                        style = BtnStyle.Tonal,
                        icon = MsIcons.Folder,
                    )
                }
            }
            if (supportsUpload) {
                Text(
                    stringResource(R.string.job_upload_limit_hint, Fmt.bytes(caps!!.uploadMaxBytes)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (showFolderSheet) {
        ColabFolderSheet(
            w = w,
            folderFallback = caps?.localFolderName ?: "MotionSalt_Input",
            onDismiss = { showFolderSheet = false },
            onRefresh = a.onLoadColabFiles,
            onOpenColab = { showFolderSheet = false; a.onOpenColabBrowser() },
            onPick = { name -> showFolderSheet = false; a.onPickColabFile(name) },
            onDelete = a.onDeleteColabFile,
        )
    }
}

@Composable
private fun ColabFolderSheet(
    w: WorkState,
    folderFallback: String,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onOpenColab: () -> Unit,
    onPick: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val listing = (w.colabFiles as? Loadable.Ready)?.value
    val folderName = listing?.folder ?: folderFallback
    MsSheet(onDismiss, stringResource(R.string.colab_folder_title, folderName)) {
        Text(
            stringResource(R.string.colab_folder_hint, folderName),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MsButton(
                stringResource(R.string.job_open_colab_browser),
                onOpenColab,
                Modifier.weight(1f).testTag("colab_folder_open_browser_btn"),
                style = BtnStyle.Tonal,
                icon = MsIcons.OpenInNew,
            )
            MsButton(
                stringResource(R.string.colab_folder_refresh),
                onRefresh,
                Modifier.testTag("colab_folder_refresh_btn"),
                style = BtnStyle.Text,
                icon = MsIcons.Refresh,
                loading = w.colabFiles is Loadable.Loading,
            )
        }
        when (val state = w.colabFiles) {
            null, Loadable.Loading -> {
                SkeletonCard(lines = 2)
            }
            is Loadable.Failed -> {
                StateBlock(
                    MsIcons.Error,
                    stringResource(R.string.colab_folder_load_failed),
                    state.message,
                    tone = Tone.Warning,
                    primary = stringResource(R.string.colab_folder_refresh) to onRefresh,
                )
            }
            is Loadable.Ready -> {
                val data = state.value
                Text(
                    stringResource(R.string.colab_folder_disk_free, "%.1f".format(java.util.Locale.US, data.diskFreeGb)),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("colab_folder_disk_free"),
                )
                if (data.files.isEmpty()) {
                    InfoRow(stringResource(R.string.colab_folder_empty, data.folder), tone = Tone.Info)
                } else {
                    data.files.forEach { file ->
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth().testTag("colab_folder_item_${file.name}"),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(file.name, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                                    Text(
                                        if (!file.settled) stringResource(R.string.colab_folder_settling) else Fmt.bytes(file.sizeBytes),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (!file.settled) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                if (file.inUse) {
                                    StatusPill(stringResource(R.string.colab_folder_in_use), Tone.Info)
                                } else {
                                    MsButton(
                                        stringResource(R.string.colab_folder_pick),
                                        { onPick(file.name) },
                                        Modifier.testTag("colab_folder_pick_${file.name}"),
                                        style = BtnStyle.Tonal,
                                        enabled = file.settled,
                                    )
                                    MsIconButton(Icons.Rounded.Delete, stringResource(R.string.colab_folder_delete), { onDelete(file.name) })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceStatus(w: WorkState, s: Source?, busy: Boolean) {
    val label = when {
        w.uploading -> R.string.src_uploading
        s?.state == "downloading" -> R.string.src_downloading
        s?.state == "probing" -> R.string.src_probing
        s?.state == "ready" -> R.string.src_ready
        s?.state == "failed" -> R.string.src_failed
        else -> R.string.src_queued
    }
    Column(Modifier.animateContentSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(w.uploadName ?: s?.filename ?: stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1)
            if (s?.state == "ready") StatusPill(stringResource(R.string.src_ready), Tone.Success)
        }
        if (w.uploading) {
            val total = w.uploadTotal?.takeIf { it > 0L }
            val frac = total?.let { (w.uploadSent.toDouble() / it.toDouble()).toFloat().coerceIn(0f, 1f) }
            MsProgress(frac)
            val line = if (total != null) "${stringResource(R.string.src_uploading)} · ${Fmt.bytes(w.uploadSent)} / ${Fmt.bytes(total)}"
            else "${stringResource(R.string.src_uploading)} · ${Fmt.bytes(w.uploadSent)}"
            Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (busy && s?.state != "ready") {
            MsProgress(if (s?.state == "downloading") s.pct?.let { (it / 100).toFloat() } else null)
            val line = listOfNotNull(stringResource(label), s?.pct?.takeIf { s.state == "downloading" }?.let { "${it.toInt()}%" }, Fmt.speed(s?.speedBps), s?.etaS?.let { Fmt.eta(it) }).joinToString(" · ")
            Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (s?.meta == null) Skeleton(Modifier.fillMaxWidth(0.6f).height(14.dp))
        }
        val m = s?.meta
        if (m != null) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (m.width != null && m.height != null) StatusPill(stringResource(R.string.meta_resolution, m.width!!, m.height!!), Tone.Neutral, MsIcons.Movie)
            m.codec?.let { StatusPill(it, Tone.Neutral) }
            m.fps?.let { StatusPill(stringResource(R.string.meta_fps, "%.2f".format(java.util.Locale.US, it).trimEnd('0').trimEnd('.')), Tone.Neutral) }
            m.durationS?.takeIf { it > 0 }?.let { StatusPill(Fmt.duration(it), Tone.Neutral, MsIcons.Timer) }
            m.sizeBytes?.let { StatusPill(Fmt.bytes(it), Tone.Neutral) }
        }
    }
}

@Composable
private fun FrameCard(w: WorkState, a: NewJobActions) {
    val meta = w.source?.meta
    val duration = meta?.durationS ?: 0.0
    val isVideo = meta?.kind != "image" && duration > 0.0
    val frame by produceState<Result<ImageBitmap?>?>(null, w.frame) { value = w.frame?.let { b -> withContext(Dispatchers.Default) { Result.success(decodeBounded(b)) } } }
    MsCard {
        CardTitle(stringResource(R.string.frame_title))
        Box(Modifier.fillMaxWidth().aspectRatio(((meta?.width ?: 16).toFloat() / (meta?.height ?: 9).coerceAtLeast(1)).coerceIn(0.4f, 2.4f)).clip(MaterialTheme.shapes.large), contentAlignment = Alignment.Center) {
            val img = frame?.getOrNull()
            when {
                img != null -> Image(img, null, Modifier.fillMaxSize().testTag("frame_image"), contentScale = ContentScale.Fit)
                w.frameError != null || frame != null -> StateBlock(MsIcons.Image, stringResource(R.string.frame_error), w.frameError ?: stringResource(R.string.frame_decode_error), tone = Tone.Warning, illustration = IllustrationKind.UpscaleFrame)
                else -> Skeleton(Modifier.fillMaxSize())
            }
            if (w.frameLoading && img != null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) { MsLoading(Modifier.padding(8.dp), 32.dp) }
        }
        if (isVideo) {
            Text(stringResource(R.string.frame_time, Fmt.clock(w.t)), style = MaterialTheme.typography.labelLarge)
            val desc = stringResource(R.string.frame_slider)
            var drag by remember(w.source?.id) { mutableFloatStateOf(w.t.toFloat()) }
            LaunchedEffect(w.t) { drag = w.t.toFloat() }
            val scrubber = remember(w.source?.id, duration) { SliderState(value = w.t.toFloat(), trackRange = 0f..duration.toFloat()) }
            SideEffect { scrubber.value = drag }
            val accent = MaterialTheme.colorScheme.primary
            val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
            Slider(
                state = scrubber, onValueChange = { drag = it }, onValueChangeFinished = { a.onFrame(drag.toDouble()) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("scrubber").semantics { stateDescription = desc + " " + Fmt.clock(drag.toDouble()) },
                thumb = { Box(Modifier.size(24.dp).background(accent, CircleShape).border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)) },
                track = { slider ->
                    Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(trackColor)) {
                        Box(Modifier.fillMaxWidth((slider.value / duration.toFloat()).coerceIn(0f, 1f)).fillMaxHeight().background(accent))
                    }
                },
            )
        }
        PreviewSection(w, a)
    }
}

@Composable
private fun PreviewSection(w: WorkState, a: NewJobActions) {
    val p = w.preview
    val decoded by key(p) {
        produceState<Pair<ImageBitmap?, ImageBitmap?>?>(null) {
            if (p is PreviewState.Ready) value = withContext(Dispatchers.Default) {
                val after = decodeBounded(p.after, 2400)
                after to if (after == null) null else p.before?.let { decodeBounded(it, 2400) }
            }
        }
    }
    val decoding = p is PreviewState.Ready && decoded == null
    val working = p is PreviewState.Working || decoding
    Column(Modifier.animateContentSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (p) {
            is PreviewState.Ready -> {
                val before = decoded?.second
                val shown = decoded?.first
                if (shown != null) {
                    CompareView(shown, before)
                    val info = p.info
                    val line = listOfNotNull(
                        if (info.width != null && info.height != null) stringResource(R.string.preview_info, info.width!!, info.height!!, "%.1f s".format(java.util.Locale.US, info.totalS ?: 0.0)) else null,
                        if (before == null) stringResource(R.string.preview_no_before) else null,
                    ).joinToString("\n")
                    if (line.isNotBlank()) Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    info.notes.firstOrNull()?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                } else if (decoding) {
                    PreviewPlaceholder(R.string.preview_fetching, w.source)
                } else StateBlock(MsIcons.Image, stringResource(R.string.preview_failed_title), stringResource(R.string.frame_decode_error), Modifier.testTag("preview_error"), tone = Tone.Error, primary = stringResource(R.string.preview_retry) to a.onPreview)
            }
            is PreviewState.Failed -> StateBlock(MsIcons.Error, stringResource(R.string.preview_failed_title), p.message, Modifier.testTag("preview_error"), Tone.Error, illustration = IllustrationKind.AlertCrest, primary = if (p.retryable) stringResource(R.string.preview_retry) to a.onPreview else null)
            is PreviewState.Working -> {
                PreviewPlaceholder(when (p.step) { "running" -> R.string.preview_running; "fetching" -> R.string.preview_fetching; else -> R.string.preview_queued }, w.source)
            }
            PreviewState.Idle -> Unit
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MsButton(stringResource(R.string.preview_action), a.onPreview, Modifier.weight(1f).testTag("preview_button"), BtnStyle.Tonal, MsIcons.Compare, loading = working, loadingText = stringResource(R.string.preview_working), enabled = !w.frameLoading)
            if (p is PreviewState.Ready) MsButton(stringResource(R.string.preview_close), a.onClosePreview, style = BtnStyle.Text)
        }
    }
}

@Composable
private fun PreviewPlaceholder(label: Int, source: Source?) {
    MsProgress(null)
    Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("preview_loading"))
    Skeleton(Modifier.fillMaxWidth().aspectRatio(((source?.meta?.width ?: 16).toFloat() / (source?.meta?.height ?: 9).coerceAtLeast(1)).coerceIn(0.4f, 2.4f)), MaterialTheme.shapes.large)
}

@Composable
private fun PresetsCard(w: WorkState, a: NewJobActions) {
    if (w.caps !is Loadable.Ready) return
    val ctx = LocalContext.current
    val snack = LocalSnack.current
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var manage by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<String?>(null) }
    var exporting by remember { mutableStateOf<Pair<String, String?>?>(null) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) a.onImportPresetUri(uri)
    }
    val savedMsg = stringResource(R.string.preset_saved_to_downloads, exporting?.first ?: "preset.msupreset")
    val saveFailMsg = stringResource(R.string.preset_save_failed)
    MsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardTitle(stringResource(R.string.preset_title), Modifier.weight(1f))
            if (w.userPresets.isNotEmpty()) MsButton(stringResource(R.string.preset_manage), { manage = true }, style = BtnStyle.Text)
            MsButton(stringResource(R.string.preset_save), { saving = true }, style = BtnStyle.Tonal, icon = MsIcons.Tune)
        }
        if (w.userPresets.isEmpty()) Text(stringResource(R.string.preset_empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            w.userPresets.forEach { n -> AssistChip({ a.onApplyPreset(n) }, { Text(n) }, Modifier.heightIn(min = 48.dp)) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MsButton(
                stringResource(R.string.preset_import),
                { importer.launch(arrayOf("*/*")) },
                Modifier.weight(1f).testTag("import_preset_btn"),
                style = BtnStyle.Text,
                icon = MsIcons.Upload,
            )
            MsButton(
                stringResource(R.string.preset_export),
                { exporting = "MotionSalt Preset" to null },
                Modifier.weight(1f).testTag("export_preset_btn"),
                style = BtnStyle.Text,
                icon = MsIcons.Share,
            )
        }
    }
    if (saving) NameDialog(stringResource(R.string.preset_save), "") { n -> saving = false; if (n != null) a.onSavePreset(n) }
    renaming?.let { old -> NameDialog(stringResource(R.string.preset_rename), old) { n -> renaming = null; if (n != null) a.onRenamePreset(old, n) } }
    exporting?.let { (initialName, savedPresetName) ->
        ExportPresetDialog(
            initialName = initialName,
            onDismiss = { exporting = null },
            onShare = { name ->
                val json = a.onExportPresetJson(name, savedPresetName)
                exporting = null
                runCatching { ctx.startActivity(PresetStorage.buildShareIntent(ctx, name, json)) }
            },
            onSaveToDownloads = { name ->
                val json = a.onExportPresetJson(name, savedPresetName)
                val fileName = com.motionsalt.core.PresetCodec.safeFileName(name)
                val uri = PresetStorage.saveToDownloads(ctx, name, json)
                exporting = null
                scope.launch {
                    snack.showSnackbar(if (uri != null) ctx.getString(R.string.preset_saved_to_downloads, fileName) else saveFailMsg)
                }
            },
        )
    }
    if (manage) MsSheet({ manage = false }, stringResource(R.string.preset_title)) {
        w.userPresets.forEach { n ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(n, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                MsIconButton(MsIcons.Share, stringResource(R.string.preset_export), { manage = false; exporting = n to n })
                MsIconButton(Icons.Rounded.Edit, stringResource(R.string.preset_rename), { manage = false; renaming = n })
                MsIconButton(Icons.Rounded.Delete, stringResource(R.string.preset_delete), { a.onDeletePreset(n) })
            }
        }
    }
}

@Composable
private fun ExportPresetDialog(
    initialName: String,
    onDismiss: () -> Unit,
    onShare: (String) -> Unit,
    onSaveToDownloads: (String) -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.preset_export_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    singleLine = true,
                    label = { Text(stringResource(R.string.preset_name)) },
                    modifier = Modifier.fillMaxWidth().testTag("export_preset_name_field"),
                )
                MsButton(
                    stringResource(R.string.preset_share),
                    { onShare(name) },
                    Modifier.fillMaxWidth().testTag("share_preset_btn"),
                    style = BtnStyle.Tonal,
                    icon = MsIcons.Share,
                    enabled = name.isNotBlank(),
                )
                MsButton(
                    stringResource(R.string.preset_save_downloads),
                    { onSaveToDownloads(name) },
                    Modifier.fillMaxWidth().testTag("save_downloads_preset_btn"),
                    style = BtnStyle.Text,
                    icon = MsIcons.Download,
                    enabled = name.isNotBlank(),
                )
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.preset_cancel)) } },
    )
}

@Composable
fun PresetImportDialog(
    result: PresetImportResult,
    connected: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (name: String, applyNow: Boolean) -> Unit,
) {
    when (result) {
        is PresetImportResult.Error -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(stringResource(R.string.preset_import_error_title)) },
                text = { Text(result.message) },
                confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.colab_got_it)) } },
            )
        }
        is PresetImportResult.Valid -> {
            val p = result.preset
            var name by remember(p.name) { mutableStateOf(p.name) }
            var editingName by remember(p.name) { mutableStateOf(false) }
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(stringResource(R.string.preset_import_title)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (editingName) {
                            OutlinedTextField(
                                value = name,
                                onValueChange = { name = it.take(40) },
                                singleLine = true,
                                label = { Text(stringResource(R.string.preset_name)) },
                                modifier = Modifier.fillMaxWidth().testTag("import_preset_name_field"),
                            )
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(stringResource(R.string.preset_name), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("import_preset_name_text"))
                                }
                                MsIconButton(
                                    Icons.Rounded.Edit,
                                    stringResource(R.string.preset_rename),
                                    { editingName = true },
                                    Modifier.testTag("edit_import_preset_name_btn"),
                                )
                            }
                        }
                        Column(
                            modifier = Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            p.migratedFromVersion?.let { v ->
                                InfoRow(stringResource(R.string.preset_import_migrated, v), tone = Tone.Info)
                            }
                            if (p.clampedKeys.isNotEmpty()) {
                                InfoRow(stringResource(R.string.preset_import_clamped, p.clampedKeys.joinToString(", ")), tone = Tone.Warning)
                            }
                            if (p.ignoredKeys.isNotEmpty()) {
                                InfoRow(stringResource(R.string.preset_import_ignored, p.ignoredKeys.joinToString(", ")), tone = Tone.Info)
                            }
                            Text(stringResource(R.string.preset_import_changes), style = MaterialTheme.typography.labelLarge)
                            if (p.diffs.isEmpty()) {
                                Text(stringResource(R.string.preset_import_no_changes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                p.diffs.forEach { d ->
                                    val line = if (d.oldValue != null) "${d.label}: ${d.oldValue} -> ${d.newValue}" else "${d.label}: ${d.newValue}"
                                    Text(line, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = { onConfirm(name, true) },
                        enabled = name.isNotBlank(),
                        modifier = Modifier.testTag("confirm_import_preset_btn"),
                    ) {
                        Text(stringResource(if (connected) R.string.preset_import_apply else R.string.preset_import_save_only))
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss, modifier = Modifier.testTag("cancel_import_preset_btn")) {
                        Text(stringResource(R.string.preset_cancel))
                    }
                },
            )
        }
    }
}

@Composable
private fun NameDialog(title: String, initial: String, done: (String?) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = { done(null) }, title = { Text(title) },
        text = { OutlinedTextField(text, { text = it.take(40) }, singleLine = true, label = { Text(stringResource(R.string.preset_name)) }) },
        confirmButton = { TextButton({ done(text) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.preset_save_confirm)) } },
        dismissButton = { TextButton({ done(null) }) { Text(stringResource(R.string.preset_cancel)) } },
    )
}

@Composable
private fun SettingsCard(w: WorkState, a: NewJobActions) {
    when (val c = w.caps) {
        Loadable.Loading -> { SkeletonCard(lines = 3); SkeletonCard(lines = 3) }
        is Loadable.Failed -> StateBlock(MsIcons.Tune, stringResource(R.string.settings_loading_failed), c.message, tone = Tone.Warning, primary = stringResource(R.string.settings_retry) to a.onRetryCaps)
        is Loadable.Ready -> {
            val kind = w.source?.meta?.kind ?: "video"
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.settings_title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                MsButton(stringResource(R.string.settings_reset), a.onResetParams, style = BtnStyle.Text)
            }
            c.value.groups.forEachIndexed { i, g ->
                val controls = c.value.controls.filter { it.group == g.id && (it.appliesTo == "both" || it.appliesTo == kind) && Settings.condition(it.visibleWhen, w.params) }
                if (controls.isNotEmpty()) SettingGroup(g.title, initiallyOpen = i == 0) { controls.forEach { ctl -> ControlRow(ctl, w.params, a.onParam) } }
            }
        }
    }
}

/** One schema control. Option and value types follow the backend: numbers stay numbers. */
@Composable
fun ControlRow(c: Control, params: JSONObject, onParam: (String, Any) -> Unit) {
    val enabled = Settings.condition(c.enabledWhen, params)
    val current = params.opt(c.key) ?: c.default
    Column(Modifier.fillMaxWidth().testTag("ctl_" + c.key), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        when (c.type) {
            "toggle" -> Row(Modifier.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(c.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Switch(current == true, { onParam(c.key, it) }, enabled = enabled)
            }
            "slider" -> {
                val min = (c.min ?: 0.0).toFloat(); val max = (c.max ?: 100.0).toFloat(); val step = (c.step ?: 1.0).toFloat().coerceAtLeast(0.0001f)
                val integral = step % 1f == 0f && min % 1f == 0f
                var v by remember(c.key, current) { mutableFloatStateOf(((current as? Number)?.toFloat() ?: min).coerceIn(min, max)) }
                Row { Text(c.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge); Text(if (integral) "${v.toInt()}" else "%.2f".format(java.util.Locale.US, v), style = MaterialTheme.typography.labelLarge) }
                Slider(v, { v = it }, Modifier.heightIn(min = 48.dp), enabled = enabled, valueRange = min..max, steps = (((max - min) / step).toInt() - 1).coerceIn(0, 200),
                    onValueChangeFinished = { onParam(c.key, if (integral) v.toInt() else v.toDouble()) })
            }
            else -> {
                Text(c.label, style = MaterialTheme.typography.bodyLarge)
                val shown = current?.toString().orEmpty()
                if (c.options.size <= 4) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    c.options.forEach { o -> FilterChip(o == shown, { if (enabled) onParam(c.key, coerce(current ?: c.default, o)) }, { Text(o) }, Modifier.heightIn(min = 48.dp), enabled = enabled) }
                } else {
                    var open by remember { mutableStateOf(false) }
                    Box {
                        OutlinedButton({ open = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = enabled) { Text(shown, Modifier.weight(1f), maxLines = 1) }
                        DropdownMenu(open, { open = false }) { c.options.forEach { o -> DropdownMenuItem({ Text(o) }, { open = false; onParam(c.key, coerce(current ?: c.default, o)) }) } }
                    }
                }
            }
        }
        c.help?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        when (c.preview) { "no" -> Text(stringResource(R.string.settings_not_in_preview), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant); "encoder_only" -> Text(stringResource(R.string.settings_encoder_only), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant); else -> Unit }
    }
}

/** Keeps the backend type: if the existing value is a number the option text becomes a number again. */
fun coerce(original: Any?, option: String): Any = when (original) {
    is Int -> option.toIntOrNull() ?: option.toDoubleOrNull() ?: option
    is Long -> option.toLongOrNull() ?: option
    is Double -> option.toDoubleOrNull() ?: option
    is Boolean -> option.toBooleanStrictOrNull() ?: option
    else -> option
}

@Composable
private fun StartBar(w: WorkState, setupDone: Boolean, a: NewJobActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        w.startError?.let { InfoRow(it, tone = Tone.Error) }
        MsButton(stringResource(R.string.job_start), a.onStart, Modifier.fillMaxWidth().testTag("start_job"), large = true, loading = w.starting, loadingText = stringResource(R.string.job_starting), enabled = w.sourceReady && setupDone)
        if (!setupDone) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.job_start_blocked_setup), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            MsButton(stringResource(R.string.job_open_setup), a.onOpenSetup, style = BtnStyle.Text)
        } else if (!w.sourceReady) Text(stringResource(R.string.job_start_blocked_source), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
