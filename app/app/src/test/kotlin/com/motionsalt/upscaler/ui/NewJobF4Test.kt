package com.motionsalt.upscaler.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.motionsalt.core.Capabilities
import com.motionsalt.core.ColabFilesListing
import com.motionsalt.core.ColabInputFile
import com.motionsalt.core.DEFAULT_UPLOAD_MAX_BYTES
import com.motionsalt.core.Pairing
import com.motionsalt.core.Protocol
import com.motionsalt.upscaler.MsuApp
import com.motionsalt.upscaler.R
import com.motionsalt.upscaler.data.Loadable
import com.motionsalt.upscaler.data.SessionRepository
import com.motionsalt.upscaler.data.WorkState
import com.motionsalt.upscaler.data.Workspace
import com.motionsalt.upscaler.ui.theme.MsTheme
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayInputStream
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = MsuApp::class)
class NewJobF4Test {
    @get:Rule val compose = createComposeRule()

    private fun app() = ApplicationProvider.getApplicationContext<MsuApp>()
    private var server: HttpServer? = null

    @After
    fun tearDown() {
        Workspace.reset()
        SessionRepository.disconnect()
        SessionRepository.toConnect()
        SessionRepository.allowInsecure = false
        SessionRepository.startService = true
        com.motionsalt.upscaler.colab.ColabHostManager.stopColabSession()
        com.motionsalt.upscaler.colab.ColabHostManager.removeAllAccounts()
        server?.stop(0)
        server = null
    }

    private fun caps(upload: Boolean, local: Boolean, maxBytes: Long = DEFAULT_UPLOAD_MAX_BYTES): Capabilities =
        Capabilities.parse(
            JSONObject(
                """{"groups":[],"controls":[],"presets":[],
                    "features":{"pause":false,"upload":$upload,"local_files":$local},
                    "limits":{"upload_max_bytes":$maxBytes,"local_folder":"MotionSalt_Input"}}""",
            ),
        )

    @Test
    fun hidesDirectInputWhenOldNotebookDoesNotAdvertiseThem() {
        compose.setContent {
            MsTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    NewJobScreen(
                        w = WorkState(caps = Loadable.Ready(caps(upload = false, local = false))),
                        setupDone = true,
                        a = NewJobActions({}, {}, {}, {}, {}, {}, { _, _ -> }, {}, {}, {}, {}, { _, _ -> }, {}, {}, {}),
                    )
                }
            }
        }
        compose.onNodeWithTag("upload_video_btn").assertDoesNotExist()
        compose.onNodeWithTag("pick_colab_folder_btn").assertDoesNotExist()
    }

    @Test
    fun oversizedGuidanceAndColabFolderSheetRenderAndPick() {
        var openedBrowser = 0
        var pickedName: String? = null
        val listing = ColabFilesListing(
            folder = "MotionSalt_Input",
            path = "/content/MotionSalt_Input",
            files = listOf(
                ColabInputFile("big_raw.mp4", 900L * 1024L * 1024L, 1000.0, 12.0, settled = true, inUse = false),
                ColabInputFile("uploading.mp4", 300L * 1024L * 1024L, 1010.0, 1.0, settled = false, inUse = false),
            ),
            diskFreeGb = 54.3,
            totalBytes = 1_200L * 1024L * 1024L,
            maxUploadBytes = DEFAULT_UPLOAD_MAX_BYTES,
        )
        compose.setContent {
            MsTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    NewJobScreen(
                        w = WorkState(
                            caps = Loadable.Ready(caps(upload = true, local = true)),
                            uploadTooLarge = true,
                            uploadTooLargeBytes = 250L * 1024L * 1024L,
                            colabFiles = Loadable.Ready(listing),
                        ),
                        setupDone = true,
                        a = NewJobActions(
                            onUrl = {}, onLoad = {}, onClearSource = {}, onFrame = {},
                            onPreview = {}, onClosePreview = {}, onParam = { _, _ -> }, onResetParams = {},
                            onRetryCaps = {}, onSavePreset = {}, onApplyPreset = {}, onRenamePreset = { _, _ -> },
                            onDeletePreset = {}, onStart = {}, onOpenSetup = {},
                            onOpenColabBrowser = { openedBrowser++ },
                            onPickColabFile = { pickedName = it },
                        ),
                    )
                }
            }
        }
        compose.onNodeWithTag("upload_video_btn").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("pick_colab_folder_btn").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(app().getString(R.string.job_upload_too_large)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("open_colab_for_upload_btn").performScrollTo().performClick()
        assertEquals(1, openedBrowser)

        compose.onNodeWithTag("pick_colab_folder_btn").performClick()
        compose.onNodeWithTag("colab_folder_disk_free").assertIsDisplayed()
        compose.onNodeWithTag("colab_folder_pick_uploading.mp4").assertIsNotEnabled()
        compose.onNodeWithTag("colab_folder_pick_big_raw.mp4").assertIsEnabled().performClick()
        assertEquals("big_raw.mp4", pickedName)
    }

    @Test
    fun workspaceUploadRefusesOverCapWithoutNetworkAndStreamsValidUpload() {
        val uploadRequests = AtomicInteger(0)
        var lastUploadedSize = 0
        var lastAuth = ""
        val srv = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).also { server = it }
        srv.createContext("/api/v1/") { ex ->
            val path = ex.requestURI.path
            val bodyBytes = ex.requestBody.readBytes()
            val (code, resp) = when {
                path == "/api/v1/health" -> 200 to """{"session_id":"f4t","api_version":"1.0.0","min_app_version":"1.0.0","gpu":{"name":"Fake T4","mem_total_mb":15360},"setup":{"state":"done","percent":100},"engine":{"state":"ready"},"watchdog":"working","last_seq":0}"""
                path == "/api/v1/capabilities" -> 200 to """{"groups":[],"controls":[],"presets":[],"features":{"upload":true,"local_files":true,"stop":true},"limits":{"upload_max_bytes":1024,"local_folder":"MotionSalt_Input"}}"""
                path == "/api/v1/setup/status" -> 200 to """{"state":"done","percent":100,"steps":[]}"""
                path == "/api/v1/jobs" -> 200 to """{"jobs":[]}"""
                path == "/api/v1/logs" -> 200 to """{"events":[],"last_seq":0,"has_more":false,"session_id":"f4t"}"""
                path == "/api/v1/sources/upload" -> {
                    uploadRequests.incrementAndGet()
                    lastUploadedSize = bodyBytes.size
                    lastAuth = ex.requestHeaders.getFirst("Authorization").orEmpty()
                    201 to """{"id":"src1","url":"phone upload","origin":"upload","state":"ready","progress":{"pct":100},"filename":"clip.mp4","meta":{"kind":"video","width":128,"height":96,"fps":24.0,"duration_s":2.0,"has_audio":false}}"""
                }
                path == "/api/v1/sources/src1/frame" -> 200 to "JPEG"
                path == "/api/v1/colab-files" -> 200 to """{"folder":"MotionSalt_Input","files":[{"name":"giant.mp4","size_bytes":500000000,"modified_at":10.0,"age_s":60.0,"settled":true,"in_use":false}],"disk_free_gb":40.2,"total_bytes":500000000}"""
                path == "/api/v1/sources/local" -> 202 to """{"id":"loc1","url":"colab folder","origin":"colab_folder","state":"probing","progress":{},"filename":"giant.mp4"}"""
                path == "/api/v1/sources/loc1" -> 200 to """{"id":"loc1","url":"colab folder","origin":"colab_folder","state":"ready","progress":{"pct":100},"filename":"giant.mp4","meta":{"kind":"video","width":1920,"height":1080,"fps":24.0,"duration_s":10.0,"has_audio":true}}"""
                path == "/api/v1/sources/loc1/frame" -> 200 to "JPEG"
                else -> 404 to """{"error":{"message":"not found"}}"""
            }
            val out = resp.toByteArray()
            ex.sendResponseHeaders(code, out.size.toLong())
            ex.responseBody.use { it.write(out) }
        }
        srv.start()

        val appCtx = app()
        SessionRepository.init(appCtx)
        SessionRepository.startService = false
        SessionRepository.allowInsecure = true
        val pair = Pairing("http://127.0.0.1:${srv.address.port}", "tok4", "f4t")
        SessionRepository.connect(Protocol.encode(pair))
        waitUntil { SessionRepository.state.value.phase == com.motionsalt.upscaler.data.Phase.Connected }

        Workspace.loadCaps()
        waitUntil { Workspace.state.value.caps is Loadable.Ready }

        // 1. Over advertised 1024-byte cap -> refused before any HTTP request
        Workspace.uploadPickedForTest("huge.mp4", 2048L, "video/mp4") { ByteArrayInputStream(ByteArray(2048)) }
        waitUntil { Workspace.state.value.uploadTooLarge }
        assertEquals(0, uploadRequests.get())
        assertEquals(2048L, Workspace.state.value.uploadTooLargeBytes)

        // 2. Under cap -> streams raw body with Bearer header
        Workspace.uploadPickedForTest("clip.mp4", 512L, "video/mp4") { ByteArrayInputStream(ByteArray(512) { 7 }) }
        waitUntil { Workspace.state.value.source?.id == "src1" }
        assertEquals(1, uploadRequests.get())
        assertEquals(512, lastUploadedSize)
        assertEquals("Bearer tok4", lastAuth)

        // 3. List & pick from Colab folder
        Workspace.loadColabFiles()
        waitUntil { Workspace.state.value.colabFiles is Loadable.Ready }
        val listed = (Workspace.state.value.colabFiles as Loadable.Ready).value
        assertEquals("MotionSalt_Input", listed.folder)
        assertEquals("giant.mp4", listed.files.single().name)

        Workspace.pickColabFile("giant.mp4")
        waitUntil { Workspace.state.value.source?.id == "loc1" && Workspace.state.value.sourceReady }
        assertEquals("colab_folder", Workspace.state.value.source?.origin)
    }

    private fun waitUntil(timeoutMs: Long = 10_000L, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            shadowOf(app().mainLooper).idleFor(java.time.Duration.ofMillis(100))
            if (cond()) return
            Thread.sleep(20)
        }
        assertTrue("Condition timed out (phase=${SessionRepository.state.value.phase}, caps=${Workspace.state.value.caps}, src=${Workspace.state.value.source?.id}:${Workspace.state.value.source?.state}, busy=${Workspace.state.value.sourceBusy}, err=${Workspace.state.value.sourceError})", cond())
    }
}
