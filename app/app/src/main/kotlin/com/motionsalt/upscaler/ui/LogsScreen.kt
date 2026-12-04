package com.motionsalt.upscaler.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.motionsalt.core.LogEvent
import com.motionsalt.core.LogRow
import com.motionsalt.core.LogRows
import com.motionsalt.upscaler.LogFilter
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.ui.components.*
import com.motionsalt.upscaler.ui.theme.Ms
import com.motionsalt.upscaler.ui.theme.MsMono
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where the screen reads from; the app passes the SQLite store, tests pass an in-memory fake. */
class LogsSource(val page: (LogFilter, Long, Int) -> List<LogEvent>, val export: (LogFilter, OutputStream) -> Unit, val tick: StateFlow<Long>)

private const val PAGE = 300
private val SOURCES = listOf("system", "setup", "pip", "download", "engine", "ffmpeg", "gpu", "app")

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LogsScreen(src: LogsSource, beats: Boolean, onBeats: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    val snack = LocalSnack.current
    val scope = rememberCoroutineScope()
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
        hasOlder = events.size >= PAGE; loading = false; follow = true
    }
    LaunchedEffect(tick) {
        if (follow && !loading) events = withContext(Dispatchers.IO) { src.page(filter, Long.MAX_VALUE, PAGE) }
    }
    val rows = remember(events) { LogRows.build(events) }
    LaunchedEffect(rows.size, follow) { if (follow && rows.isNotEmpty()) listState.scrollToItem(rows.lastIndex) }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress to (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) }
            .distinctUntilChanged().collect { (scrolling, last) -> if (scrolling) follow = last >= listState.layoutInfo.totalItemsCount - 2 }
    }
    LaunchedEffect(listState, events) {
        snapshotFlow { listState.firstVisibleItemIndex }.distinctUntilChanged().collect { idx ->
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
            val ok = withContext(Dispatchers.IO) { runCatching { ctx.contentResolver.openOutputStream(uri)?.use { src.export(filter, it) } ?: error("no stream") }.isSuccess }
            snack.showSnackbar(ctx.getString(if (ok) R.string.logs_exported else R.string.logs_export_failed))
        }
    }
    var menu by remember { mutableStateOf(false) }
    val filtersActive = level.isNotEmpty() || source.isNotEmpty() || query.isNotBlank()

    Column(Modifier.fillMaxSize()) {
        AppTopBar(stringResource(R.string.logs_title), actions = {
            MsIconButton(Icons.Rounded.Search, stringResource(R.string.logs_search), { searching = !searching })
            Box {
                MsIconButton(Icons.Rounded.MoreVert, stringResource(R.string.logs_menu), { menu = true })
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.logs_beats)) }, { onBeats(!beats) }, trailingIcon = { Switch(beats, null) })
                    DropdownMenuItem({ Text(stringResource(R.string.logs_copy_visible)) }, {
                        menu = false; copyToClipboard(ctx, "log", events.takeLast(500).joinToString("\n") { it.line() }); scope.launch { snack.showSnackbar(ctx.getString(R.string.logs_copied)) }
                    })
                    DropdownMenuItem({ Text(stringResource(R.string.logs_share)) }, { menu = false; shareText(ctx, "MotionSalt log", events.takeLast(200).joinToString("\n") { it.line() }) })
                    DropdownMenuItem({ Text(stringResource(R.string.logs_export)) }, { menu = false; export.launch("motionsalt-log.txt") })
                }
            }
        })
        CenteredColumnWide {
            Column(Modifier.fillMaxSize()) {
                if (searching) OutlinedTextField(
                    query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("log_search"), singleLine = true,
                    placeholder = { Text(stringResource(R.string.logs_search)) }, shape = MaterialTheme.shapes.large,
                )
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    listOf("" to R.string.logs_level_all, "info" to R.string.logs_level_info, "warn" to R.string.logs_level_warn, "error" to R.string.logs_level_error).forEach { (v, label) ->
                        FilterChip(level == v, { level = v }, { Text(stringResource(label)) }, Modifier.heightIn(min = 48.dp).testTag("level_$v"))
                    }
                    var open by remember { mutableStateOf(false) }
                    Box {
                        FilterChip(source.isNotEmpty(), { open = true }, { Text(source.ifEmpty { stringResource(R.string.logs_source_all) }) }, Modifier.heightIn(min = 48.dp))
                        DropdownMenu(open, { open = false }) {
                            DropdownMenuItem({ Text(stringResource(R.string.logs_source_all)) }, { source = ""; open = false })
                            SOURCES.forEach { s -> DropdownMenuItem({ Text(s) }, { source = s; open = false }) }
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        loading -> Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { repeat(8) { Skeleton(Modifier.fillMaxWidth(if (it % 3 == 0) 0.6f else 1f).height(14.dp)) } }
                        events.isEmpty() && filtersActive -> StateBlock(Icons.Rounded.Search, stringResource(R.string.logs_nomatch_title), stringResource(R.string.logs_nomatch_body), secondary = stringResource(R.string.logs_clear_filters) to { level = ""; source = ""; query = "" })
                        events.isEmpty() -> StateBlock(MsIcons.Terminal, stringResource(R.string.logs_empty_title), stringResource(R.string.logs_empty_body))
                        else -> LazyColumn(modifier = Modifier.fillMaxSize().testTag("log_list"), state = listState, contentPadding = PaddingValues(bottom = 88.dp)) {
                            if (loadingOlder) item(key = "older") { Text(stringResource(R.string.logs_older_loading), Modifier.padding(16.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            items(rows, key = { it.key }) { row ->
                                when (row) {
                                    is LogRow.Header -> Text(row.stage.uppercase(), Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    is LogRow.Beats -> Text(stringResource(R.string.logs_beats_row, row.count), Modifier.padding(horizontal = 16.dp, vertical = 2.dp), style = MsMono, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .7f))
                                    is LogRow.Line -> LogLine(row.e) { copyToClipboard(ctx, "log", row.e.message); scope.launch { snack.showSnackbar(ctx.getString(R.string.logs_copied)) } }
                                }
                            }
                        }
                    }
                    if (!follow && rows.isNotEmpty()) ExtendedFloatingActionButton(
                        text = { Text(stringResource(R.string.logs_latest)) }, icon = { Icon(MsIcons.ArrowDownward, null) },
                        onClick = { follow = true; scope.launch { listState.scrollToItem(rows.lastIndex) } },
                        modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).testTag("jump_latest"),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LogLine(e: LogEvent, onCopy: () -> Unit) {
    val color = when (e.level) { "error" -> MaterialTheme.colorScheme.error; "warn" -> Ms.colors.warning; "success" -> Ms.colors.success; "debug" -> MaterialTheme.colorScheme.onSurfaceVariant; else -> MaterialTheme.colorScheme.onSurface }
    var open by remember { mutableStateOf(false) }
    val time = remember(e.seq) { java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date((e.ts * 1000).toLong())) }
    Row(Modifier.fillMaxWidth().combinedClickable(onClick = { open = !open }, onLongClick = onCopy).padding(horizontal = 16.dp, vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.width(3.dp).heightIn(min = 16.dp).background(if (e.level == "info" || e.level == "debug") Color.Transparent else color))
        Text(time, style = MsMono, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(e.message, Modifier.weight(1f), style = MsMono, color = color, maxLines = if (open) Int.MAX_VALUE else 3)
    }
}

@Composable
private fun CenteredColumnWide(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) { Box(Modifier.widthIn(max = 840.dp)) { content() } }
}
