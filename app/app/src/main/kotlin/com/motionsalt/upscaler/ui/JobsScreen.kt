package com.motionsalt.upscaler.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.motionsalt.core.Job
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.ui.components.*

@Composable
fun JobsScreen(s: SessionState, onOpen: (Job) -> Unit, onDelete: (String) -> Unit, onNewJob: () -> Unit) {
    var deleting by remember { mutableStateOf<Job?>(null) }
    Column(Modifier.fillMaxSize()) {
        AppTopBar(stringResource(R.string.jobs_title))
        CenteredColumn {
            val jobs = s.jobs
            when {
                jobs == null -> Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { repeat(3) { SkeletonCard(lines = 2) } }
                jobs.isEmpty() -> StateBlock(MsIcons.Movie, stringResource(R.string.jobs_empty_title), stringResource(R.string.jobs_empty_body), primary = stringResource(R.string.jd_new_job) to onNewJob)
                else -> LazyColumn(Modifier.testTag("jobs_list"), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val active = jobs.filter { it.active }; val done = jobs.filterNot { it.active }
                    if (active.isNotEmpty()) item { SectionLabel(stringResource(R.string.jobs_active), "active_jobs_heading") }
                    items(active, key = { it.id }) { JobRow(it, onOpen, null) }
                    if (done.isNotEmpty()) item { SectionLabel(stringResource(R.string.jobs_finished), "finished_jobs_heading") }
                    items(done, key = { it.id }) { JobRow(it, onOpen) { deleting = it } }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }
    deleting?.let { j ->
        MsSheet({ deleting = null }, stringResource(R.string.jobs_delete_title), stringResource(R.string.jobs_delete_body)) {
            MsButton(stringResource(R.string.jobs_delete), { deleting = null; onDelete(j.id) }, Modifier.fillMaxWidth(), danger = true, large = true)
            MsButton(stringResource(R.string.preset_cancel), { deleting = null }, Modifier.fillMaxWidth(), BtnStyle.Text)
        }
    }
}

@Composable
private fun SectionLabel(text: String, tag: String) = Text(text, Modifier.testTag(tag).padding(top = 8.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun JobRow(j: Job, onOpen: (Job) -> Unit, onDelete: (() -> Unit)?) {
    val created = j.createdAt?.let { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date((it * 1000).toLong())) }
    MsCard(onClick = { onOpen(j) }, padding = 16.dp) {
        androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(j.outputName ?: j.stageTitle ?: j.id.take(8), style = MaterialTheme.typography.titleSmall, maxLines = 1)
                if (created != null) Text(created, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StatusPill(stringResource(jobStateLabel(j.state)), jobTone(j.state))
            if (onDelete != null) MsIconButton(Icons.Rounded.Delete, stringResource(R.string.jobs_delete), onDelete)
        }
        if (j.active) MsProgress(if (j.state == "queued") null else j.pct?.let { (it / 100).toFloat() }, paused = j.state == "paused")
        else if (j.outputBytes != null) Text(Fmt.bytes(j.outputBytes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
