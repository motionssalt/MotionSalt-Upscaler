package com.motionsalt.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ModelsTest {
    private fun health(setup: String = "done", engine: String = "ready", job: String? = null, pct: Int = 100) = Health.parse(JSONObject(
        """{"session_id":"s1","gpu":{"available":true,"name":"Tesla T4","mem_total_mb":15360,"mem_used_mb":100,"util":3,"temp_c":40},
        "setup":{"state":"$setup","percent":$pct,"current_step":"dependencies"},"engine":{"state":"$engine","mode":"onnx","message":null},
        "active_job":${if (job == null) "null" else "\"$job\""},"queue_length":0,"disk_free_gb":50.5,"watchdog":"idle","last_seq":9}"""))

    @Test fun jsonNullNeverBecomesTextNull() {
        val h = health()
        assertNull(h.activeJob); assertNull(h.engineMessage); assertEquals("Tesla T4", h.gpu?.name)
    }

    @Test fun noGpuParsesToNull() {
        val h = Health.parse(JSONObject("""{"session_id":"s","gpu":null,"setup":{"state":"idle","percent":0},"engine":{"state":"unloaded"}}"""))
        assertNull(h.gpu); assertEquals("unloaded", h.engineState)
    }

    @Test fun setupStatusParsesSubSteps() {
        val st = SetupStatus.parse(JSONObject("""{"state":"running","percent":28,"current_step":"dependencies","steps":[
            {"id":"gpu_check","title":"Detect GPU","state":"done","percent":100,"took_s":0.04,"sub":[]},
            {"id":"dependencies","title":"Install dependencies","state":"running","percent":28,"sub":[{"id":"numpy","title":"NumPy","state":"skipped","percent":100}],
             "error":null,"speed_bps":null}]}"""))
        assertEquals(2, st.steps.size); assertEquals(1, st.doneCount); assertEquals("dependencies", st.running?.id)
        assertEquals("NumPy", st.steps[1].sub[0].title); assertNull(st.steps[1].speedBps)
    }

    @Test fun jobParsesAndNotificationMapsAllStates() {
        val job = Job.parse(JSONObject("""{"id":"j","source_id":"x","state":"running","stage":{"id":"p1","title":"Upscaling","index":1,"total":2},
            "stages":[],"progress":{"pct":47.4,"frame":10,"frames":20,"fps":12.4,"eta_s":240,"elapsed_s":5},"watchdog":{"state":"working","since_output_s":2}}"""))
        val running = NotificationModel.from(SessionSnapshot(health = health(job = "j"), job = job, latestLine = "frame 10"))
        assertEquals(NotifKind.JobRunning, running.kind); assertEquals("Upscaling · 47%", running.title); assertEquals(47, running.progress)
        assertTrue(running.text.contains("Pass 1 of 2")); assertTrue(running.text.contains("12.4 fps")); assertTrue(running.text.contains("ETA 4 min"))
        assertTrue(NotifAction.Cancel in running.actions && NotifAction.Disconnect in running.actions)

        val idle = NotificationModel.from(SessionSnapshot(health = health()))
        assertEquals(NotifKind.Idle, idle.kind); assertEquals("Tesla T4 · Ready", idle.text); assertEquals(NotifChannel.Idle, idle.channel)

        val setup = NotificationModel.from(SessionSnapshot(health = health(setup = "running", pct = 28), latestLine = "Downloading wheel"))
        assertEquals(NotifKind.Setup, setup.kind); assertEquals(28, setup.progress)

        val lost = NotificationModel.from(SessionSnapshot(reachable = false, failures = 4, secondsSinceUpdate = 34))
        assertEquals(NotifKind.Lost, lost.kind); assertTrue(lost.indeterminate); assertTrue(lost.text.contains("34 s")); assertEquals(listOf(NotifAction.Reopen), lost.actions)

        val done = NotificationModel.from(SessionSnapshot(health = health(), finishedJobId = "j"))
        assertEquals(NotifKind.Done, done.kind); assertEquals(NotifChannel.Alert, done.channel)
    }

    @Test fun livenessMapping() {
        assertEquals(Liveness.Offline, Liveness.from("working", false))
        assertEquals(Liveness.Stalled, Liveness.from("stalled", true))
        assertEquals(Liveness.Live, Liveness.from("working", true))
        assertEquals("Colab worker stopped", Liveness.sentence("dead", null))
    }

    @Test fun capabilitiesParse() {
        val c = Capabilities.parse(JSONObject("""{"groups":[{"id":"main","title":"Main"}],"controls":[
            {"key":"scale","type":"choice","label":"Scale","group":"main","default":"2x","options":["2x","4x"],"applies_to":"both","preview":"yes"},
            {"key":"quality","type":"slider","label":"Quality","group":"main","default":18,"min":10,"max":30,"step":1,"visible_when":{"key":"encoder","equals":"x264"}}],
            "presets":[],"features":{"pause":false}}"""))
        assertEquals(2, c.controls.size); assertEquals(listOf("2x", "4x"), c.controls[0].options); assertEquals(30.0, c.controls[1].max!!, 0.0)
        assertEquals("2x", c.defaults().getString("scale"))
    }

    @Test fun colabHostIndicatorAppearsInNotifications() {
        val standalone = NotificationModel.from(SessionSnapshot(colabHostAccountNickname = "Backup GPU"))
        assertEquals("Colab session active (Backup GPU)", standalone.title)
        assertTrue(NotifAction.OpenColab in standalone.actions)
        assertTrue(NotifAction.StopColab in standalone.actions)

        val pairedIdle = NotificationModel.from(SessionSnapshot(health = health(), colabHostAccountNickname = "Main T4"))
        assertTrue(pairedIdle.text.contains("Colab session active (Main T4)"))
        assertTrue(NotifAction.OpenColab in pairedIdle.actions)
    }

    @Test fun capabilitiesF4CompatibilityAndUploadPolicy() {
        val oldNb = Capabilities.parse(JSONObject("{\"groups\":[],\"controls\":[],\"presets\":[],\"features\":{\"pause\":false}}"))
        assertFalse(oldNb.uploadSupported)
        assertFalse(oldNb.localFilesSupported)
        assertFalse(oldNb.stopSupported)
        assertEquals(DEFAULT_UPLOAD_MAX_BYTES, oldNb.uploadMaxBytes)

        val newNb = Capabilities.parse(JSONObject("{\"groups\":[],\"controls\":[],\"presets\":[],\"features\":{\"upload\":true,\"local_files\":true,\"stop\":true},\"limits\":{\"upload_max_bytes\":209715200,\"local_folder\":\"MotionSalt_Input\"}}"))
        assertTrue(newNb.uploadSupported)
        assertTrue(newNb.localFilesSupported)
        assertTrue(newNb.stopSupported)
        assertEquals(209715200L, newNb.uploadMaxBytes)
        assertEquals("MotionSalt_Input", newNb.localFolderName)

        assertEquals(UploadSizeCheck.Allowed, UploadPolicy.checkSize(209715200L, 209715200L))
        assertEquals(UploadSizeCheck.Allowed, UploadPolicy.checkSize(null, 209715200L))
        val over = UploadPolicy.checkSize(209715201L, 209715200L)
        assertTrue(over is UploadSizeCheck.TooLarge)
    }

    @Test fun colabFilesListingAndSourceOriginParse() {
        val listing = ColabFilesListing.parse(JSONObject("{\"folder\":\"MotionSalt_Input\",\"path\":\"/content/MotionSalt_Input\",\"disk_free_gb\":42.5,\"total_bytes\":1024,\"max_upload_bytes\":209715200,\"files\":[{\"name\":\"big.mp4\",\"size_bytes\":1024,\"modified_at\":1000.0,\"age_s\":10.0,\"settled\":true,\"in_use\":false}]}"))
        assertEquals("MotionSalt_Input", listing.folder)
        assertEquals(42.5, listing.diskFreeGb, 0.01)
        assertEquals(1, listing.files.size)
        assertEquals("big.mp4", listing.files[0].name)
        assertTrue(listing.files[0].settled)
        assertFalse(listing.files[0].inUse)

        val src = Source.parse(JSONObject("{\"id\":\"s1\",\"url\":\"colab folder\",\"origin\":\"colab_folder\",\"state\":\"ready\",\"progress\":{},\"filename\":\"big.mp4\"}"))
        assertEquals("colab_folder", src.origin)
    }
}
