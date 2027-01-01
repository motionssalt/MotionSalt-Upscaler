package com.motionsalt.upscaler.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.motionsalt.core.LogEvent
import com.motionsalt.core.LogRow
import com.motionsalt.core.LogRows
import com.motionsalt.upscaler.LogFilter
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.ui.components.*
import com.motionsalt.upscaler.ui.theme.Ms
import com.motionsalt.upscaler.ui.theme.MsEyebrow
import com.motionsalt.upscaler.ui.theme.MsMono
import com.motionsalt.upscaler.ui.theme.MsMonoSmall
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the screen reads from; the app passes the SQLite store, tests pass an in-memory fake. */
class LogsSource(
    val page: (LogFilter, Long, Int) -> List<LogEvent>,
    val export: (LogFilter, OutputStream) -> Unit,
    val tick: StateFlow<Long>,
)

private const val PAGE = 300
private val SOURCES = listOf("system", "setup", "pip", "download", "engine", "ffmpeg", "gpu", "app")

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LogsScreen(src: LogsSource, beats: Boolean, onBeats: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val snack = LocalSnack.current
    val haptic = rememberHaptics()
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val mc = Ms.colors
    var level by rememberSaveable { mutableStateOf("") }
    var source by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var debounced by remember { mutableStateOf(query) }
    LaunchedEffect(query) { delay(250); debounced = query }

    val filter = LogFilter(level, source, "", debounced.trim(), beats)
    var events by remember { mutableStateOf<List<LogEvent>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var hasOlder by remember { mutableStateOf(false) }
    var loadingOlder by remember { mutableStateOf(false) }
    var follow by remember { mutableStateOf(true) }
    val listState = rememberLazyListState()
    val tick by src.tick.collectAsStateWithLifecycle()

    LaunchedEffect(filter) {
        loading = true
        events = withContext(Dispatchers.IO) { src.page(filter, Long.MAX_VALUE, PAGE) }
        hasOlder = events.size >= PAGE
        loading = false
        follow = true
    }
    LaunchedEffect(tick) {
        if (follow && !loading) events = withContext(Dispatchers.IO) { src.page(filter, Long.MAX_VALUE, PAGE) }
    }
    val rows = remember(events) { LogRows.build(events) }
    LaunchedEffect(rows.size, follow) { if (follow && rows.isNotEmpty()) listState.scrollToItem(rows.lastIndex) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) }
            .distinctUntilChanged()
            .collect { (scrolling, last) -> if (scrolling) follow = last >= listState.layoutInfo.totalItemsCount - 2 }
    }
    LaunchedEffect(listState, events) {
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { idx ->
                if (idx < 15 && hasOlder && !loadingOlder && events.isNotEmpty() && !loading) {
                    loadingOlder = true
                    val older = withContext(Dispatchers.IO) { src.page(filter, events.first().seq, PAGE) }
                    hasOlder = older.size >= PAGE
                    val merged = older + events
                    events = if (merged.size > 8000 && !follow) merged.take(8000) else merged
                    loadingOlder = false
                }
            }
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openOutputStream(uri)?.use { src.export(filter, it) } ?: error("no stream") }.isSuccess
            }
            snack.showSnackbar(ctx.getString(if (ok) R.string.logs_exported else R.string.logs_export_failed))
        }
    }

    var menu by remember { mutableStateOf(false) }
    val filtersActive = level.isNotEmpty() || source.isNotEmpty() || query.isNotBlank()

    Column(Modifier.fillMaxSize().background(cs.background)) {
        AppTopBar(
            stringResource(R.string.logs_title),
            actions = {
                MsIconButton(Icons.Rounded.Search, stringResource(R.string.logs_search), { searching = !searching })
                Box {
                    MsIconButton(Icons.Rounded.MoreVert, stringResource(R.string.logs_menu), { menu = true })
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text(stringResource(R.string.logs_beats)) }, { onBeats(!beats) }, trailingIcon = { Switch(beats, null) })
                        DropdownMenuItem({ Text(stringResource(R.string.logs_copy_visible)) }, {
                            menu = false
                            haptic(HapticFeedbackType.LongPress)
                            copyToClipboard(ctx, "log", events.takeLast(500).joinToString("\n") { it.line() })
                            scope.launch { snack.showSnackbar(ctx.getString(R.string.logs_copied)) }
                        })
                        DropdownMenuItem({ Text(stringResource(R.string.logs_share)) }, {
                            menu = false
                            shareText(ctx, "MotionSalt log", events.takeLast(200).joinToString("\n") { it.line() })
                        })
                        DropdownMenuItem({ Text(stringResource(R.string.logs_export)) }, {
                            menu = false
                            export.launch("motionsalt-log.txt")
                        })
                    }
                }
            },
        )
        CenteredColumnWide {
            Column(Modifier.fillMaxSize()) {
                if (searching) {
                    OutlinedTextField(
                        query,
                        { query = it },
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("log_search"),
                        singleLine = true,
                        textStyle = MsMono,
                        leadingIcon = { Icon(Icons.Rounded.Search, null, Modifier.size(18.dp)) },
                        placeholder = { Text(stringResource(R.string.logs_search)) },
                        shape = RoundedCornerShape(16.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = mc.consoleBg,
                            unfocusedContainerColor = mc.consoleBg,
                            focusedBorderColor = cs.primary,
                            unfocusedBorderColor = mc.cardBorder,
                        ),
                    )
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf(
                        "" to R.string.logs_level_all,
                        "info" to R.string.logs_level_info,
                        "warn" to R.string.logs_level_warn,
                        "error" to R.string.logs_level_error,
                    ).forEach { (v, label) ->
                        FilterChip(
                            selected = level == v,
                            onClick = { level = v },
                            label = { Text(stringResource(label)) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("level_$v"),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = cs.primaryContainer,
                                selectedLabelColor = cs.onPrimaryContainer,
                            ),
                        )
                    }
                    var open by remember { mutableStateOf(false) }
                    Box {
                        FilterChip(
                            selected = source.isNotEmpty(),
                            onClick = { open = true },
                            label = { Text(source.ifEmpty { stringResource(R.string.logs_source_all) }) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                        DropdownMenu(open, { open = false }) {
                            DropdownMenuItem({ Text(stringResource(R.string.logs_source_all)) }, { source = ""; open = false })
                            SOURCES.forEach { s -> DropdownMenuItem({ Text(s) }, { source = s; open = false }) }
                        }
                    }
                }
                HorizontalDivider(color = cs.outlineVariant.copy(alpha = if (mc.isDark) 0.5f else 0.6f))
                Box(Modifier.weight(1f).fillMaxWidth().background(mc.consoleBg)) {
                    when {
                        loading -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            repeat(10) { Skeleton(Modifier.fillMaxWidth(if (it % 3 == 0) 0.58f else 0.96f).height(13.dp)) }
                        }
                        events.isEmpty() && filtersActive -> StateBlock(
                            Icons.Rounded.Search,
                            stringResource(R.string.logs_nomatch_title),
                            stringResource(R.string.logs_nomatch_body),
                            illustration = IllustrationKind.Console,
                            secondary = stringResource(R.string.logs_clear_filters) to { level = ""; source = ""; query = "" },
                        )
                        events.isEmpty() -> StateBlock(
                            MsIcons.Terminal,
                            stringResource(R.string.logs_empty_title),
                            stringResource(R.string.logs_empty_body),
                            illustration = IllustrationKind.Console,
                        )
                        else -> LazyColumn(
                            modifier = Modifier.fillMaxSize().testTag("log_list"),
                            state = listState,
                            contentPadding = PaddingValues(bottom = 92.dp),
                        ) {
                            if (loadingOlder) {
                                item(key = "older") {
                                    Text(
                                        stringResource(R.string.logs_older_loading),
                                        Modifier.padding(16.dp),
                                        style = MsMonoSmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                }
                            }
                            items(rows, key = { it.key }) { row ->
                                when (row) {
                                    is LogRow.Header -> Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .background(cs.surfaceContainerHigh)
                                            .padding(vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Box(Modifier.width(3.dp).height(14.dp).background(cs.primary))
                                        Spacer(Modifier.width(12.dp))
                                        Text(
                                            row.stage.uppercase(),
                                            style = MsEyebrow,
                                            color = cs.primary,
                                        )
                                    }
                                    is LogRow.Beats -> Text(
                                        "· ${stringResource(R.string.logs_beats_row, row.count)}",
                                        Modifier.padding(horizontal = 16.dp, vertical = 3.dp),
                                        style = MsMonoSmall,
                                        color = cs.onSurfaceVariant.copy(alpha = 0.68f),
                                    )
                                    is LogRow.Line -> LogLine(row.e) {
                                        haptic(HapticFeedbackType.LongPress)
                                        copyToClipboard(ctx, "log", row.e.message)
                                        scope.launch { snack.showSnackbar(ctx.getString(R.string.logs_copied)) }
                                    }
                                }
                            }
                        }
                    }
                    if (!follow && rows.isNotEmpty()) {
                        ExtendedFloatingActionButton(
                            text = { Text(stringResource(R.string.logs_latest)) },
                            icon = { Icon(MsIcons.ArrowDownward, null) },
                            onClick = { follow = true; scope.launch { listState.scrollToItem(rows.lastIndex) } },
                            containerColor = cs.primaryContainer,
                            contentColor = cs.onPrimaryContainer,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("jump_latest"),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LogLine(e: LogEvent, onCopy: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val mc = Ms.colors
    val color = when (e.level) {
        "error" -> cs.error
        "warn" -> mc.warning
        "success" -> mc.success
        "debug" -> cs.onSurfaceVariant
        else -> cs.onSurface
    }
    var open by remember { mutableStateOf(false) }
    val time = remember(e.seq) {
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date((e.ts * 1000).toLong()))
    }
    val srcTag = remember(e.source) {
        e.source.uppercase(Locale.US).take(4).ifBlank { "SYS" }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = { open = !open }, onLongClick = onCopy)
            .padding(horizontal = 12.dp, vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .width(3.dp)
                .heightIn(min = 16.dp)
                .background(if (e.level == "info" || e.level == "debug") Color.Transparent else color),
        )
        Text(time, style = MsMonoSmall, color = cs.onSurfaceVariant.copy(alpha = 0.85f))
        Text(
            srcTag,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(cs.surfaceContainer)
                .padding(horizontal = 4.dp, vertical = 1.dp),
            style = MsMonoSmall.copy(fontSize = 9.sp, lineHeight = 12.sp),
            color = cs.onSurfaceVariant,
            maxLines = 1,
        )
        Text(
            e.message,
            Modifier.weight(1f),
            style = MsMono,
            color = color,
            maxLines = if (open) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CenteredColumnWide(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.widthIn(max = 880.dp)) { content() }
    }
}
