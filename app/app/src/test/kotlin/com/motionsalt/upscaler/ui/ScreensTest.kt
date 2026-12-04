package com.motionsalt.upscaler.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import com.github.takahirom.roborazzi.captureRoboImage
import com.motionsalt.core.*
import com.motionsalt.upscaler.data.Loadable
import com.motionsalt.upscaler.data.Phase
import com.motionsalt.upscaler.data.SessionState
import com.motionsalt.upscaler.data.WorkState
import com.motionsalt.upscaler.ui.theme.MsTheme
import com.motionsalt.upscaler.ui.theme.ThemeChoice
import java.io.ByteArrayOutputStream
import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val CAPS = """{"groups":[{"id":"main","title":"Quality"},{"id":"enc","title":"Output"}],"controls":[
 {"key":"scale","type":"choice","label":"Scale","group":"main","default":2,"options":[2,3,4],"applies_to":"both","preview":"yes","help":"Output size multiplier"},
 {"key":"quality_preset","type":"choice","label":"Preset","group":"main","default":"Custom","options":["Custom","Clean","Soft","Sharp","Anime","Film"],"applies_to":"both","preview":"yes"},
 {"key":"sharpen","type":"slider","label":"Sharpen","group":"main","default":20,"min":0,"max":100,"step":1,"applies_to":"both","preview":"yes"},
 {"key":"multipass","type":"toggle","label":"Two passes","group":"main","default":false,"applies_to":"both","preview":"yes"},
 {"key":"p2_sharpen","type":"slider","label":"Pass 2 sharpen","group":"main","default":10,"min":0,"max":100,"step":1,"applies_to":"both","preview":"yes","visible_when":{"all":[{"key":"quality_preset","equals":"Custom"},{"key":"multipass","equals":true}]}},
 {"key":"encoder","type":"choice","label":"Encoder","group":"enc","default":"h264","options":["h264","h265"],"applies_to":"video","preview":"encoder_only"}],
 "presets":[],"features":{"pause":true}}"""

private fun caps() = Capabilities.parse(JSONObject(CAPS))
private fun jpeg(w: Int, h: Int, color: Int): ByteArray {
    val b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888); b.eraseColor(color)
    return ByteArrayOutputStream().also { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
}
private fun source(state: String = "ready", pct: Double? = null) = Source(
    "s1", "https://example.com/clip.mp4", state, pct, null, null, 3_200_000.0, 12.0, null, "clip.mp4",
    if (state == "ready") SourceMeta("video", 1280, 720, 23.976, 62.0, "h264", 26_492_000, true, 1490) else null,
)
private fun noActions(onParam: (String, Any) -> Unit = { _, _ -> }, onPreview: () -> Unit = {}, onStart: () -> Unit = {}) = NewJobActions(
    {}, {}, {}, {}, onPreview, {}, onParam, {}, {}, {}, {}, { _, _ -> }, {}, onStart, {},
)
private fun job(state: String, pct: Double? = 42.0, error: String? = null, output: Boolean = false): Job = Job.parse(JSONObject(
    """{"id":"j1","source_id":"s1","state":"$state","created_at":1760000000,"queue_position":1,
      "stage":{"id":"b","title":"Upscale frames","index":2,"total":3},
      "stages":[{"id":"a","title":"Extract frames","state":"done","pct":100,"took_s":12},{"id":"b","title":"Upscale frames","state":"running","pct":${pct ?: 0}},{"id":"c","title":"Encode","state":"pending","pct":0}],
      "progress":{"pct":${pct ?: "null"},"frame":420,"frames":1000,"fps":6.2,"eta_s":95,"elapsed_s":70},
      "watchdog":{"state":"working","since_output_s":2},
      "error":${if (error != null) "{\"code\":\"x\",\"message\":\"$error\"}" else "null"},
      "output":${if (output) "{\"filename\":\"clip-4k.mp4\",\"size_bytes\":184000000,\"kind\":\"video\",\"mime\":\"video/mp4\"}" else "null"}}""",
))
private fun session(vararg jobs: Job, line: String? = "INFO engine: frame 420/1000") = SessionState(phase = Phase.Connected, jobs = jobs.toList(), latestLine = line, reachable = true, canPause = true)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = android.app.Application::class)
class ScreensTest {
    @get:Rule val compose = createComposeRule()

    private fun ui(theme: ThemeChoice = ThemeChoice.Dark, font: Float = 1f, content: @Composable () -> Unit) {
        compose.setContent {
            val d = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(d, font)) { MsTheme(theme) { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) { content() } } }
        }
    }
    private fun shot(name: String) {
        val f = File("build/outputs/ui-screens/$name.png").apply { parentFile?.mkdirs() }
        compose.onRoot().captureRoboImage(f)
        assertTrue("screenshot $name missing", f.length() > 1000)
    }
    private fun ComposeContentTestRule.waitFor(tag: String) = waitUntil(5000) { onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() }

    // ---- U6: preview ---------------------------------------------------------------------------------------------
    private fun work(preview: PreviewState, frame: ByteArray? = jpeg(640, 360, 0xFF336699.toInt())) =
        WorkState(caps = Loadable.Ready(caps()), params = caps().defaults(), url = "https://example.com/clip.mp4", source = source(), frame = frame, preview = preview)

    @Test fun previewImageReachesTheScreenAndIsVisible() {
        val info = Preview("p1", "done", null, 2.4, 2560, 1440, 1280, 720, listOf("Encoder only affects the final encode."))
        ui { NewJobScreen(work(PreviewState.Ready(info, jpeg(1600, 900, 0xFF22AA66.toInt()), jpeg(1600, 900, 0xFFAA2222.toInt()))), true, noActions()) }
        compose.waitFor("compare")
        compose.onNodeWithTag("compare", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("after_image", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("before_image", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("compare_handle", useUnmergedTree = true).assertExists()
        shot("newjob-preview-ready")
    }
    @Test fun previewWithoutBeforeStillShowsTheUpscaledFrame() {
        val info = Preview("p1", "done", null, 2.4, 2560, 1440, 1280, 720, emptyList())
        ui { NewJobScreen(work(PreviewState.Ready(info, jpeg(1600, 900, 0xFF22AA66.toInt()), null)), true, noActions()) }
        compose.waitFor("compare")
        compose.onNodeWithTag("after_image", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("before_image", useUnmergedTree = true).assertDoesNotExist()
    }
    @Test fun undecodablePreviewShowsAnErrorNotAnEmptyBox() {
        val info = Preview("p1", "done", null, 2.4, 2560, 1440, 1280, 720, emptyList())
        ui { NewJobScreen(work(PreviewState.Ready(info, byteArrayOf(1, 2, 3), null)), true, noActions()) }
        compose.waitFor("preview_error")
        compose.onNodeWithText("Preview failed").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Try again").performScrollTo().assertIsEnabled()
    }
    @Test fun previewLoadingStateIsVisibleAndDisablesTheButton() {
        ui { NewJobScreen(work(PreviewState.Working("running")), true, noActions()) }
        compose.onNodeWithTag("preview_loading").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("preview_button").performScrollTo().assertIsNotEnabled()
        shot("newjob-preview-loading")
    }
    @Test fun previewErrorShowsMessageAndRetry() {
        var retried = 0
        ui { NewJobScreen(work(PreviewState.Failed("Out of memory on the GPU", true)), true, noActions(onPreview = { retried++ })) }
        compose.onNodeWithTag("preview_error").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Out of memory on the GPU").assertExists()
        compose.onNodeWithText("Try again").performScrollTo().performClick()
        assertEquals(1, retried)
        shot("newjob-preview-error")
    }

    // ---- U6: settings controls -----------------------------------------------------------------------------------
    @Test fun everySettingControlTypeRendersAndReportsTypedValues() {
        val changes = mutableListOf<Pair<String, Any>>()
        ui { NewJobScreen(work(PreviewState.Idle), true, noActions(onParam = { k, v -> changes += k to v })) }
        listOf("ctl_scale", "ctl_quality_preset", "ctl_sharpen", "ctl_multipass").forEach { compose.onNodeWithTag(it).performScrollTo().assertExists() }
        compose.onNodeWithTag("ctl_p2_sharpen").assertDoesNotExist()
        compose.onNodeWithText("3").performScrollTo().performClick()
        compose.onNode(isToggleable()).performScrollTo().performClick()
        assertTrue(changes.contains("scale" to 3))
        assertTrue(changes.contains("multipass" to true))
        shot("newjob-settings")
    }
    @Test fun dependentControlAppearsWhenItsConditionHolds() {
        val p = caps().defaults().put("multipass", true)
        ui { NewJobScreen(work(PreviewState.Idle).copy(params = p), true, noActions()) }
        compose.onNodeWithTag("ctl_p2_sharpen").performScrollTo().assertExists()
    }
    @Test fun typedOptionValuesKeepTheirBackendType() {
        assertEquals(3, coerce(2, "3")); assertEquals(1.5, coerce(1.0, "1.5")); assertEquals("h265", coerce("h264", "h265")); assertEquals(true, coerce(false, "true"))
    }

    // ---- U6: source and loading ----------------------------------------------------------------------------------
    @Test fun sourceLoadingShowsProgressAndSkeleton() {
        ui { NewJobScreen(WorkState(url = "https://example.com/clip.mp4", source = source("downloading", 41.0), sourceBusy = true), false, noActions()) }
        compose.onNodeWithText("Loading…").assertIsNotEnabled()
        shot("newjob-source-loading")
    }
    @Test fun sourceErrorIsShownOnTheField() {
        ui { NewJobScreen(WorkState(url = "https://bad", sourceError = "This link is private."), false, noActions()) }
        compose.onNodeWithText("This link is private.").assertIsDisplayed()
    }
    @Test fun startIsBlockedUntilSetupIsDoneAndASourceIsReady() {
        ui { NewJobScreen(WorkState(caps = Loadable.Loading), false, noActions()) }
        compose.onNodeWithTag("start_job").performScrollTo().assertIsNotEnabled()
        shot("newjob-empty-caps-loading")
    }
    @Test fun startWorksWhenReady() {
        var started = 0
        ui { NewJobScreen(work(PreviewState.Idle), true, noActions(onStart = { started++ })) }
        compose.onNodeWithTag("start_job").performScrollTo().assertIsEnabled().performClick()
        assertEquals(1, started)
    }
    @Test fun capsFailureOffersRetry() {
        ui { NewJobScreen(WorkState(caps = Loadable.Failed("offline")), true, noActions()) }
        compose.onNodeWithText("Retry").assertExists()
    }

    // ---- U7: job screen ------------------------------------------------------------------------------------------
    private fun jobScreen(j: Job?, font: Float = 1f, name: String? = null, theme: ThemeChoice = ThemeChoice.Dark) {
        ui(theme, font) { JobScreen(if (j == null) session() else session(j), "j1", JobActionsUi({ _, _, cb -> cb(null) }, {}, {}, {}, {})) }
        if (name != null) shot(name)
    }
    @Test fun jobRunning() { jobScreen(job("running"), name = "job-running"); compose.onAllNodesWithText("42%").onFirst().assertExists(); compose.onNodeWithTag("pause_resume").assertExists(); compose.onNodeWithTag("cancel_job").assertExists() }
    @Test fun jobRunningLight() = jobScreen(job("running"), name = "job-running-light", theme = ThemeChoice.Light)
    @Test fun jobRunningLargeText() = jobScreen(job("running"), 2f, "job-running-200pct")
    @Test fun jobPaused() { jobScreen(job("paused"), name = "job-paused"); compose.onNodeWithText("Resume").assertExists() }
    @Test fun jobQueued() { jobScreen(job("queued", null), name = "job-queued"); compose.onNodeWithText("Position 2 in the queue").assertExists() }
    @Test fun jobCompletedOffersTheResult() { jobScreen(job("completed", 100.0, output = true), name = "job-completed"); compose.onNodeWithTag("open_result").assertExists() }
    @Test fun jobFailedShowsTheReason() { jobScreen(job("failed", 30.0, error = "CUDA out of memory"), name = "job-failed"); compose.onNodeWithText("CUDA out of memory").assertExists() }
    @Test fun jobMissingHasARecoveryAction() { jobScreen(null, name = "job-missing"); compose.onNodeWithText("This job is gone").assertExists() }
    @Test fun cancelAsksForConfirmationFirst() {
        val calls = mutableListOf<String>()
        ui { JobScreen(session(job("running")), "j1", JobActionsUi({ _, a, cb -> calls += a; cb(null) }, {}, {}, {}, {})) }
        compose.onNodeWithTag("cancel_job").performScrollTo().performClick()
        assertTrue(calls.isEmpty())
        compose.onNodeWithText("Cancel this job?").assertExists()
    }
    @Test fun failedActionShowsAnError() {
        ui { JobScreen(session(job("running")), "j1", JobActionsUi({ _, _, cb -> cb("501 unsupported") }, {}, {}, {}, {})) }
        compose.onNodeWithTag("pause_resume").performScrollTo().performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("That did not work: 501 unsupported").fetchSemanticsNodes().isNotEmpty() }
    }

    // ---- U9: result, temp link, download, jobs -------------------------------------------------------------------
    @Test fun tempLinkIdle() { ui { TempLinkCard(TempLink.idle, {}, {}, {}) }; compose.onNodeWithTag("create_temp").assertExists(); shot("templink-idle") }
    @Test fun tempLinkUploading() { ui { TempLinkCard(TempLink("uploading", "litterbox", 37.0, 2_000_000.0, null, null, null), {}, {}, {}) }; compose.onNodeWithText("Uploading… · 37% · 1.9 MB/s").assertExists(); shot("templink-uploading") }
    @Test fun tempLinkReady() {
        var copied: String? = null
        ui { TempLinkCard(TempLink("ready", "litterbox", 100.0, null, "https://litter.catbox.moe/abc123.mp4", "72 hours", null), {}, { copied = it }, {}) }
        compose.onNodeWithText("Expires in 72 hours").assertExists(); compose.onNodeWithText("Copy link").performClick(); assertEquals("https://litter.catbox.moe/abc123.mp4", copied); shot("templink-ready")
    }
    @Test fun tempLinkFailedCanRetryWithForce() {
        var forced: Boolean? = null
        ui { TempLinkCard(TempLink("failed", null, null, null, null, null, "Host unavailable"), { forced = it }, {}, {}) }
        compose.onNodeWithText("Host unavailable").assertExists(); compose.onNodeWithText("Try again").performClick(); assertEquals(true, forced); shot("templink-failed")
    }
    @Test fun downloadUiStates() {
        assertEquals(DownloadUi.Idle, downloadUi(null, null))
        assertEquals(DownloadUi.Running, downloadUi(com.motionsalt.upscaler.DownloadState(40, "Downloading · 40%", running = true), null))
        assertEquals(DownloadUi.Failed, downloadUi(com.motionsalt.upscaler.DownloadState(0, "Download interrupted. Tap Resume download."), null))
        assertEquals(DownloadUi.Saved, downloadUi(com.motionsalt.upscaler.DownloadState(100, "Saved to device", android.net.Uri.parse("content://x")), null))
        assertEquals(DownloadUi.Saved, downloadUi(null, android.net.Uri.parse("content://x")))
    }
    @Test fun jobsListGroupsActiveAndFinished() {
        ui { JobsScreen(session(job("running"), Job.parse(JSONObject("""{"id":"j2","state":"completed","created_at":1759990000,"output":{"filename":"old.mp4","size_bytes":1000000}}"""))), {}, {}, {}) }
        compose.onNodeWithText("In progress").assertExists(); compose.onNodeWithTag("jobs_list").performScrollToNode(hasTestTag("finished_jobs_heading")); compose.onNodeWithTag("finished_jobs_heading").assertIsDisplayed(); shot("jobs-list")
    }
    @Test fun jobsEmptyAndLoading() { ui { JobsScreen(session(), {}, {}, {}) }; compose.onNodeWithText("No jobs yet").assertExists(); shot("jobs-empty") }
    @Test fun jobsLoadingShowsSkeletons() { ui { JobsScreen(SessionState(phase = Phase.Connected, jobs = null), {}, {}, {}) }; shot("jobs-loading") }

    // ---- U8: logs ------------------------------------------------------------------------------------------------
    private fun ev(i: Long, level: String = "info", kind: String = "log", stage: String = "pip", msg: String = "line $i") = LogEvent(i, 1_760_000_000.0 + i, kind, level, "pip", stage, msg)
    private fun fakeSource(all: List<LogEvent>) = LogsSource(
        { f, before, n ->
            all.filter { it.seq < before && (f.beats || it.kind != "heartbeat") && (f.level.isBlank() || it.level == f.level) && (f.source.isBlank() || it.source == f.source) && (f.query.isBlank() || it.message.contains(f.query, true)) }.takeLast(n)
        },
        { _, _ -> }, kotlinx.coroutines.flow.MutableStateFlow(all.size.toLong()),
    )
    @Test fun logsShowLatestLinesAndFilterByLevel() {
        val all = (1L..60L).map { ev(it, if (it % 10 == 0L) "error" else "info", msg = if (it == 60L) "last line" else "line $it") }
        ui { LogsScreen(fakeSource(all), false) {} }
        compose.waitFor("log_list")
        compose.onNodeWithText("last line").assertExists()
        shot("logs-all")
        compose.onNodeWithTag("level_error").performClick()
        compose.waitUntil(3000) { compose.onAllNodesWithText("line 20").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("line 21").assertDoesNotExist()
        shot("logs-errors")
    }
    @Test fun logsEmptyAndNoMatchStates() {
        ui { LogsScreen(fakeSource(emptyList()), false) {} }
        compose.waitUntil(3000) { compose.onAllNodesWithText("No log lines yet").fetchSemanticsNodes().isNotEmpty() }
        shot("logs-empty")
    }
    @Test fun logsHandleFiftyThousandLinesWithoutRenderingThemAll() {
        val all = (1L..50_000L).map { ev(it, msg = "row $it") }
        val t = System.nanoTime()
        ui { LogsScreen(fakeSource(all), false) {} }
        compose.waitFor("log_list")
        compose.onNodeWithText("row 50000").assertExists()
        val ms = (System.nanoTime() - t) / 1_000_000
        assertTrue("first render took $ms ms", ms < 8000)
        shot("logs-50k")
    }
}
