package com.motionsalt.upscaler.ui

import android.net.Uri
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.aspectRatio
import com.motionsalt.core.Job
import com.motionsalt.core.Pairing
import com.motionsalt.core.TempLink
import com.motionsalt.upscaler.Api
import com.motionsalt.upscaler.Downloads
import com.motionsalt.upscaler.DownloadState
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.data.JobActions
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.ui.components.*
import kotlinx.coroutines.launch

/** What the Download button shows. Pure so it can be tested without a service. */
enum class DownloadUi { Idle, Running, Failed, Saved }
fun downloadUi(state: DownloadState?, savedUri: Uri?): DownloadUi = when {
    state?.running == true -> DownloadUi.Running
    state?.uri != null || savedUri != null -> DownloadUi.Saved
    state != null && state.message.isNotBlank() -> DownloadUi.Failed
    else -> DownloadUi.Idle
}

@Composable
fun ResultScreen(s: SessionState, id: String, onBack: () -> Unit, onNewJob: () -> Unit) {
    val job = s.jobs?.firstOrNull { it.id == id }
    val pair = s.pairing
    Column(Modifier.fillMaxSize()) {
        AppTopBar(stringResource(R.string.res_title), onBack = onBack)
        CenteredColumn {
            when {
                s.jobs == null -> Column(Modifier.padding(horizontal = 16.dp)) { SkeletonCard(lines = 4) }
                job == null || job.state != "completed" || pair == null -> StateBlock(MsIcons.Movie, stringResource(R.string.jd_missing_title), stringResource(R.string.jd_missing_body), primary = stringResource(R.string.jd_new_job) to onNewJob)
                else -> ResultBody(job, pair)
            }
        }
    }
}

@Composable
private fun ResultBody(job: Job, pair: Pairing) {
    val ctx = LocalContext.current
    val snack = LocalSnack.current
    val scope = rememberCoroutineScope()
    val dl by Downloads.states.collectAsStateValue()
    val key = Downloads.key(pair, job.id)
    val saved = remember(job.id, dl[key]) { Downloads.saved(ctx, pair, job.id) }
    val state = downloadUi(dl[key], saved)
    val temp by JobActions.temp.collectAsStateValue()
    var confirmShare by remember(job.id) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(job.id) { JobActions.loadTemp(job.id) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (job.outputKind == "image") ImageResult(pair, job) else VideoResult(pair, job)
        MsCard {
            CardTitle(job.outputName ?: stringResource(R.string.res_title))
            Text(Fmt.bytes(job.outputBytes), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when (state) {
                DownloadUi.Running -> { MsProgress((dl[key]?.progress ?: 0) / 100f); Text(dl[key]?.message.orEmpty(), style = MaterialTheme.typography.bodySmall) }
                DownloadUi.Saved -> { StatusPill(stringResource(R.string.res_saved), Tone.Success); (dl[key]?.uri ?: saved)?.let { u -> MsButton(stringResource(R.string.res_open_file), { openFile(ctx, u, job.outputMime) }, Modifier.fillMaxWidth(), BtnStyle.Tonal, MsIcons.OpenInNew) } }
                DownloadUi.Failed -> InfoRow(dl[key]?.message.orEmpty(), icon = MsIcons.Error, tone = Tone.Error)
                DownloadUi.Idle -> Text(stringResource(R.string.res_session_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (state != DownloadUi.Saved) MsButton(
                stringResource(if (state == DownloadUi.Failed) R.string.res_resume_download else R.string.res_download), { Downloads.start(ctx, job.id) },
                Modifier.fillMaxWidth().testTag("download"), icon = MsIcons.Download, large = true, loading = state == DownloadUi.Running, loadingText = stringResource(R.string.res_downloading),
            )
        }
        TempLinkCard(temp[job.id] ?: TempLink.idle, { confirmShare = it }, { url ->
            copyToClipboard(ctx, "link", url); scope.launch { snack.showSnackbar(ctx.getString(R.string.res_temp_copied)) }
        }, { url -> shareText(ctx, job.outputName ?: "MotionSalt", url) })
        Spacer(Modifier.height(16.dp))
    }
    confirmShare?.let { force ->
        MsSheet({ confirmShare = null }, stringResource(R.string.res_share_confirm_title), stringResource(R.string.res_share_confirm_body)) {
            MsButton(stringResource(R.string.res_temp_create), { confirmShare = null; JobActions.createTemp(job.id, force) }, Modifier.fillMaxWidth(), large = true)
            MsButton(stringResource(R.string.preset_cancel), { confirmShare = null }, Modifier.fillMaxWidth(), BtnStyle.Text)
        }
    }
}

private fun openFile(ctx: android.content.Context, uri: Uri, mime: String?) {
    runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, mime ?: "*/*").addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Idle, uploading, ready and failed; separate from the screen so UI tests can render each state. */
@Composable
fun TempLinkCard(t: TempLink, onCreate: (Boolean) -> Unit, onCopy: (String) -> Unit, onShare: (String) -> Unit) {
    MsCard(Modifier.testTag("temp_card")) {
        CardTitle(stringResource(R.string.res_temp_title))
        when (t.state) {
            "uploading" -> {
                MsProgress(t.pct?.takeIf { it > 0 }?.let { (it / 100).toFloat() })
                Text(listOfNotNull(stringResource(R.string.res_temp_uploading), t.pct?.takeIf { it > 0 }?.let { "${it.toInt()}%" }, Fmt.speed(t.speedBps)).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            }
            "ready" -> {
                StatusPill(stringResource(R.string.res_temp_ready), Tone.Success)
                t.expiresIn?.let { Text(stringResource(R.string.res_temp_expires, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                t.url?.let { url ->
                    CodeChip(url, { onCopy(url) })
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MsButton(stringResource(R.string.res_temp_copy), { onCopy(url) }, Modifier.weight(1f), BtnStyle.Tonal, MsIcons.ContentCopy)
                        MsButton(stringResource(R.string.res_temp_share), { onShare(url) }, Modifier.weight(1f), BtnStyle.Tonal, MsIcons.OpenInNew)
                    }
                }
            }
            "failed" -> {
                InfoRow(t.error ?: stringResource(R.string.res_temp_failed), icon = MsIcons.Error, tone = Tone.Error)
                MsButton(stringResource(R.string.res_temp_retry), { onCreate(true) }, Modifier.fillMaxWidth(), BtnStyle.Tonal)
            }
            else -> {
                Text(stringResource(R.string.res_temp_body), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                MsButton(stringResource(R.string.res_temp_create), { onCreate(false) }, Modifier.fillMaxWidth().testTag("create_temp"), BtnStyle.Tonal, MsIcons.Link)
            }
        }
    }
}

@Composable
private fun ImageResult(pair: Pairing, job: Job) {
    val img by produceState<ImageResultState>(ImageResultState.Loading, job.id) {
        value = try {
            val b = Api.bytes(pair, "/jobs/${job.id}/thumbnail")
            val d = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { decodeBounded(b, 2400) }
            if (d != null) ImageResultState.Ok(d) else ImageResultState.Failed
        } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; ImageResultState.Failed }
    }
    when (val i = img) {
        ImageResultState.Loading -> Skeleton(Modifier.fillMaxWidth().aspectRatio(16f / 9f), MaterialTheme.shapes.large)
        ImageResultState.Failed -> StateBlock(MsIcons.Image, stringResource(R.string.preview_failed_title), stringResource(R.string.res_player_error), tone = Tone.Warning)
        is ImageResultState.Ok -> CompareView(i.bitmap, null)
    }
}
private sealed interface ImageResultState { data object Loading : ImageResultState; data object Failed : ImageResultState; data class Ok(val bitmap: androidx.compose.ui.graphics.ImageBitmap) : ImageResultState }

/** Streams from Colab with Range requests (the backend supports them); released with the composition. */
@OptIn(UnstableApi::class)
@Composable
private fun VideoResult(pair: Pairing, job: Job) {
    val ctx = LocalContext.current
    var failed by remember { mutableStateOf(false) }
    val player = remember(job.id) {
        val http = OkHttpDataSource.Factory(Api.http).setDefaultRequestProperties(mapOf("Authorization" to "Bearer " + pair.token))
        ExoPlayer.Builder(ctx).setMediaSourceFactory(DefaultMediaSourceFactory(http)).build().apply {
            setMediaItem(MediaItem.fromUri(pair.url + "/api/v1/jobs/${job.id}/output")); prepare()
            addListener(object : Player.Listener { override fun onPlayerError(error: PlaybackException) { failed = true } })
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    if (failed) StateBlock(MsIcons.Movie, stringResource(R.string.preview_failed_title), stringResource(R.string.res_player_error), tone = Tone.Warning)
    else AndroidView({ PlayerView(it).apply { this.player = player; setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS) } }, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(MaterialTheme.shapes.large).testTag("player"))
}

@Composable
private fun <T> kotlinx.coroutines.flow.StateFlow<T>.collectAsStateValue(): State<T> = this.collectAsStateWithLifecycle()
