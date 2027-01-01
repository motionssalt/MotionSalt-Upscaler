package com.motionsalt.upscaler.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.motionsalt.core.Job
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.ui.components.*
import com.motionsalt.upscaler.ui.theme.Ms
import com.motionsalt.upscaler.ui.theme.MsMonoSmall

@Composable
fun JobsScreen(
    s: SessionState,
    onOpen: (Job) -> Unit,
    onDelete: (String) -> Unit,
    onNewJob: () -> Unit,
) {
    var deleting by remember { mutableStateOf<Job?>(null) }
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().background(cs.background)) {
        AppTopBar(stringResource(R.string.jobs_title))
        CenteredColumn {
            val jobs = s.jobs
            when {
                jobs == null -> Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) { repeat(3) { SkeletonCard(lines = 2) } }

                jobs.isEmpty() -> StateBlock(
                    MsIcons.Movie,
                    stringResource(R.string.jobs_empty_title),
                    stringResource(R.string.jobs_empty_body),
                    illustration = IllustrationKind.FilmStrip,
                    primary = stringResource(R.string.jd_new_job) to onNewJob,
                )

                else -> LazyColumn(
                    Modifier.testTag("jobs_list"),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val active = jobs.filter { it.active }
                    val done = jobs.filterNot { it.active }
                    if (active.isNotEmpty()) {
                        item {
                            SectionHeader(
                                stringResource(R.string.jobs_active),
                                Modifier.testTag("active_jobs_heading").padding(top = 4.dp),
                                trailing = "${active.size}",
                                uppercase = false,
                            )
                        }
                        items(active, key = { it.id }) { JobRow(it, onOpen, null) }
                    }
                    if (done.isNotEmpty()) {
                        item {
                            SectionHeader(
                                stringResource(R.string.jobs_finished),
                                Modifier.testTag("finished_jobs_heading").padding(top = if (active.isNotEmpty()) 12.dp else 4.dp),
                                trailing = "${done.size}",
                                uppercase = false,
                            )
                        }
                        items(done, key = { it.id }) { JobRow(it, onOpen) { deleting = it } }
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            }
        }
    }
    deleting?.let { j ->
        MsSheet({ deleting = null }, stringResource(R.string.jobs_delete_title), stringResource(R.string.jobs_delete_body)) {
            MsButton(
                stringResource(R.string.jobs_delete),
                { deleting = null; onDelete(j.id) },
                Modifier.fillMaxWidth(),
                danger = true,
                large = true,
            )
            MsButton(stringResource(R.string.preset_cancel), { deleting = null }, Modifier.fillMaxWidth(), BtnStyle.Text)
        }
    }
}

@Composable
private fun JobRow(j: Job, onOpen: (Job) -> Unit, onDelete: (() -> Unit)?) {
    val cs = MaterialTheme.colorScheme
    val mc = Ms.colors
    val created = j.createdAt?.let {
        java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
            .format(java.util.Date((it * 1000).toLong()))
    }
    val (badgeBg, badgeFg, badgeIcon) = when (j.state) {
        "completed" -> Triple(mc.successContainer, mc.success, Icons.Rounded.CheckCircle)
        "failed" -> Triple(cs.errorContainer, cs.error, MsIcons.Error)
        "running" -> Triple(cs.primaryContainer, cs.primary, MsIcons.Bolt)
        "paused" -> Triple(mc.warningContainer, mc.warning, MsIcons.Pause)
        else -> Triple(cs.surfaceContainerHighest, cs.onSurfaceVariant, MsIcons.Movie)
    }

    MsCard(
        onClick = { onOpen(j) },
        padding = 16.dp,
        cornerRadius = 20.dp,
        borderColor = if (j.state == "running") cs.primary.copy(alpha = 0.36f) else mc.cardBorder,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(badgeBg)
                    .border(1.dp, badgeFg.copy(alpha = 0.25f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(badgeIcon, null, Modifier.size(20.dp), tint = badgeFg)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    j.outputName ?: j.stageTitle ?: j.id.take(8),
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = listOfNotNull(
                    created,
                    if (!j.active) Fmt.bytes(j.outputBytes).takeIf { j.outputBytes != null } else null,
                ).joinToString(" · ")
                if (meta.isNotBlank()) {
                    Text(meta, style = MsMonoSmall, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            StatusPill(stringResource(jobStateLabel(j.state)), jobTone(j.state), live = j.state == "running")
            if (onDelete != null) {
                MsIconButton(Icons.Rounded.Delete, stringResource(R.string.jobs_delete), onDelete)
            }
        }
        if (j.active) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MsProgress(
                    if (j.state == "queued") null else j.pct?.let { (it / 100).toFloat() },
                    modifier = Modifier.weight(1f),
                    paused = j.state == "paused",
                )
                if (j.pct != null && j.state != "queued") {
                    Text(
                        "${j.pct!!.toInt()}%",
                        style = MsMonoSmall,
                        color = cs.primary,
                    )
                }
            }
        }
    }
}
