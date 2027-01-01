package com.motionsalt.core

import org.json.JSONArray
import org.json.JSONObject

/** Null-safe readers: org.json turns JSON null into the string "null", which must never reach the UI. */
fun JSONObject.s(key: String): String? = if (isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }
fun JSONObject.d(key: String): Double? = if (isNull(key)) null else optDouble(key).takeUnless { it.isNaN() }
fun JSONObject.i(key: String): Int? = d(key)?.toInt()
fun JSONObject.l(key: String): Long? = d(key)?.toLong()
fun JSONObject.o(key: String): JSONObject? = if (isNull(key)) null else optJSONObject(key)
fun JSONObject.a(key: String): List<JSONObject> = if (isNull(key)) emptyList() else optJSONArray(key).objects()
fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

data class Gpu(val name: String, val memTotalMb: Int, val memUsedMb: Int, val util: Int, val tempC: Int?) {
    companion object {
        fun parse(r: JSONObject?): Gpu? {
            if (r == null || r.optBoolean("available", true).not()) return null
            val name = r.s("name") ?: return null
            return Gpu(name, r.i("mem_total_mb") ?: 0, r.i("mem_used_mb") ?: 0, r.i("util") ?: 0, r.i("temp_c"))
        }
    }
}

data class Health(
    val sessionId: String, val gpu: Gpu?, val setupState: String, val setupPercent: Int, val setupStep: String?,
    val engineState: String, val engineMode: String?, val engineMessage: String?, val activeJob: String?,
    val queueLength: Int, val diskFreeGb: Double?, val watchdog: String, val lastSeq: Long,
) {
    companion object {
        fun parse(r: JSONObject): Health {
            val setup = r.o("setup"); val engine = r.o("engine")
            return Health(
                r.s("session_id").orEmpty(), Gpu.parse(r.o("gpu")), setup?.s("state") ?: "idle", setup?.i("percent") ?: 0,
                setup?.s("current_step"), engine?.s("state") ?: "unloaded", engine?.s("mode"), engine?.s("message"),
                r.s("active_job"), r.i("queue_length") ?: 0, r.d("disk_free_gb"), r.s("watchdog") ?: "idle", r.l("last_seq") ?: 0,
            )
        }
    }
}

data class SubStep(val id: String, val title: String, val state: String, val percent: Int, val message: String?, val tookS: Double?)
data class SetupStep(
    val id: String, val title: String, val state: String, val percent: Int, val message: String?, val bytes: Long?, val totalBytes: Long?,
    val speedBps: Double?, val tookS: Double?, val sub: List<SubStep>, val errorMessage: String?, val logExcerpt: List<String>,
)
data class SetupStatus(val state: String, val percent: Int, val currentStep: String?, val steps: List<SetupStep>) {
    val doneCount get() = steps.count { it.state == "done" || it.state == "skipped" }
    val running get() = steps.firstOrNull { it.state == "running" } ?: steps.firstOrNull { it.id == currentStep }
    val failed get() = steps.firstOrNull { it.state == "failed" }
    companion object {
        fun parse(r: JSONObject) = SetupStatus(
            r.s("state") ?: "idle", r.i("percent") ?: 0, r.s("current_step"),
            r.a("steps").map { st ->
                SetupStep(
                    st.s("id").orEmpty(), st.s("title").orEmpty(), st.s("state") ?: "pending", st.i("percent") ?: 0, st.s("message"),
                    st.l("bytes"), st.l("total_bytes"), st.d("speed_bps"), st.d("took_s"),
                    st.a("sub").map { SubStep(it.s("id").orEmpty(), it.s("title").orEmpty(), it.s("state") ?: "pending", it.i("percent") ?: 0, it.s("message"), it.d("took_s")) },
                    st.o("error")?.s("message"), st.o("error")?.optJSONArray("log_excerpt")?.let { arr -> (0 until arr.length()).map { arr.optString(it) } } ?: emptyList(),
                )
            },
        )
    }
}

data class SourceMeta(val kind: String, val width: Int?, val height: Int?, val fps: Double?, val durationS: Double?, val codec: String?, val sizeBytes: Long?, val hasAudio: Boolean, val frames: Int?)
const val DEFAULT_UPLOAD_MAX_BYTES: Long = 200L * 1024L * 1024L

data class Source(
    val id: String, val url: String, val state: String, val pct: Double?, val bytes: Long?, val total: Long?, val speedBps: Double?, val etaS: Double?,
    val error: String?, val filename: String?, val meta: SourceMeta?, val origin: String? = null,
) {
    companion object {
        fun parse(r: JSONObject): Source {
            val p = r.o("progress"); val m = r.o("meta")
            return Source(
                r.s("id").orEmpty(), r.s("url").orEmpty(), r.s("state") ?: "queued", p?.d("pct"), p?.l("bytes"), p?.l("total"), p?.d("speed_bps"), p?.d("eta_s"),
                r.o("error")?.s("message"), r.s("filename"),
                m?.let { SourceMeta(it.s("kind") ?: "video", it.i("width"), it.i("height"), it.d("fps"), it.d("duration_s"), it.s("codec"), it.l("size_bytes"), it.optBoolean("has_audio", false), it.i("nb_frames")) },
                r.s("origin"),
            )
        }
    }
}

data class Preview(val id: String, val state: String, val error: String?, val totalS: Double?, val width: Int?, val height: Int?, val inWidth: Int?, val inHeight: Int?, val notes: List<String>) {
    companion object {
        fun parse(r: JSONObject) = Preview(
            r.s("id").orEmpty(), r.s("state") ?: "queued", r.o("error")?.s("message") ?: r.s("error").takeIf { r.opt("error") is String },
            r.o("timings")?.d("total_s"), r.i("width"), r.i("height"), r.i("in_width"), r.i("in_height"),
            r.optJSONArray("notes")?.let { arr -> (0 until arr.length()).map { arr.optString(it) } } ?: emptyList(),
        )
    }
}

/** Stage timing reported by the engine (additive `speed` field; absent on older backends). */
data class SpeedReport(val fps: Double, val frames: Long, val stages: List<Pair<String, Double>>, val bottleneck: String?, val engine: String?) {
    val stageLine get() = stages.joinToString(" · ") { "${it.first} ${"%.1f".format(java.util.Locale.US, it.second)} ms" }

    companion object {
        private val NAMES = listOf(
            "decode_wait" to "decode wait", "upload" to "to GPU", "inference" to "model", "blend" to "blend",
            "detail" to "detail", "pack" to "pack", "download" to "from GPU", "encode" to "encode",
        )

        fun parse(r: JSONObject?): SpeedReport? {
            if (r == null) return null
            val fps = r.d("fps") ?: return null
            val st = r.o("stages")
            val engine = r.o("engine")?.let { e ->
                listOfNotNull(e.s("backend"), e.s("precision"), e.i("scale")?.let { "${it}x" }, if (e.optBoolean("cuda_graph")) "CUDA graph" else null)
                    .joinToString(" ").takeIf { it.isNotBlank() }
            }
            val stages = NAMES.mapNotNull { (key, name) -> st?.o(key)?.d("ms")?.takeIf { it >= 0.05 }?.let { name to it } }
            return SpeedReport(fps, r.l("frames") ?: 0, stages, r.s("bottleneck_label"), engine)
        }
    }
}

data class JobStage(val id: String, val title: String, val state: String, val pct: Double, val tookS: Double?)
data class Job(
    val id: String, val sourceId: String, val state: String, val createdAt: Double?, val finishedAt: Double?, val queuePosition: Int?,
    val stageId: String?, val stageTitle: String?, val stageIndex: Int?, val stageTotal: Int?, val stages: List<JobStage>,
    val pct: Double?, val frame: Long?, val frames: Long?, val fps: Double?, val etaS: Double?, val elapsedS: Double?,
    val watchdog: String?, val sinceOutputS: Double?, val error: String?, val outputName: String?, val outputBytes: Long?, val outputKind: String?, val outputMime: String?, val outputSha256: String? = null,
    val speed: SpeedReport? = null,
) {
    val active get() = state == "running" || state == "queued" || state == "paused"
    companion object {
        fun parse(r: JSONObject): Job {
            val st = r.o("stage"); val p = r.o("progress"); val w = r.o("watchdog"); val out = r.o("output")
            return Job(
                r.s("id").orEmpty(), r.s("source_id").orEmpty(), r.s("state") ?: "queued", r.d("created_at"), r.d("finished_at"), r.i("queue_position"),
                st?.s("id"), st?.s("title"), st?.i("index"), st?.i("total"),
                r.a("stages").map { JobStage(it.s("id").orEmpty(), it.s("title").orEmpty(), it.s("state") ?: "pending", it.d("pct") ?: 0.0, it.d("took_s")) },
                p?.d("pct"), p?.l("frame"), p?.l("frames"), p?.d("fps"), p?.d("eta_s"), p?.d("elapsed_s"),
                w?.s("state"), w?.d("since_output_s"), r.o("error")?.s("message"),
                out?.s("filename"), out?.l("size_bytes"), out?.s("kind"), out?.s("mime"), out?.s("sha256"),
                SpeedReport.parse(r.o("speed")),
            )
        }
    }
}

data class TempLink(val state: String, val host: String?, val pct: Double?, val speedBps: Double?, val url: String?, val expiresIn: String?, val error: String?) {
    companion object {
        val idle = TempLink("idle", null, null, null, null, null, null)
        fun parse(r: JSONObject) = TempLink(r.s("state") ?: "idle", r.s("host"), r.o("progress")?.d("pct"), r.o("progress")?.d("speed_bps"), r.s("url"), r.s("expires_in"), r.s("error"))
    }
}

data class Control(
    val key: String, val type: String, val label: String, val group: String, val default: Any?, val options: List<String>,
    val min: Double?, val max: Double?, val step: Double?, val help: String?, val appliesTo: String, val preview: String, val enabledWhen: JSONObject?, val visibleWhen: JSONObject?,
)
data class SettingGroupDef(val id: String, val title: String)
data class Capabilities(
    val groups: List<SettingGroupDef>,
    val controls: List<Control>,
    val presets: List<JSONObject>,
    val pauseSupported: Boolean,
    val schema: JSONObject,
    val uploadSupported: Boolean = false,
    val localFilesSupported: Boolean = false,
    val stopSupported: Boolean = false,
    val uploadMaxBytes: Long = DEFAULT_UPLOAD_MAX_BYTES,
    val localFolderName: String = "MotionSalt_Input",
) {
    fun defaults(): JSONObject = Settings.defaults(schema)
    companion object {
        fun parse(r: JSONObject): Capabilities {
            val controls = r.a("controls").map { c ->
                Control(
                    c.getString("key"), c.optString("type", "choice"), c.optString("label", c.getString("key")), c.optString("group", ""), if (c.isNull("default")) null else c.get("default"),
                    c.optJSONArray("options")?.let { arr -> (0 until arr.length()).map { arr.get(it).toString() } } ?: emptyList(),
                    c.d("min"), c.d("max"), c.d("step"), c.s("help"), c.s("applies_to") ?: "both", c.s("preview") ?: "yes", c.o("enabled_when"), c.o("visible_when"),
                )
            }
            val features = r.o("features")
            val limits = r.o("limits")
            return Capabilities(
                groups = r.a("groups").map { SettingGroupDef(it.s("id").orEmpty(), it.s("title").orEmpty()) },
                controls = controls,
                presets = r.a("presets"),
                pauseSupported = features?.optBoolean("pause", false) ?: false,
                schema = r,
                uploadSupported = features?.optBoolean("upload", false) ?: false,
                localFilesSupported = features?.optBoolean("local_files", false) ?: false,
                stopSupported = features?.optBoolean("stop", false) ?: false,
                uploadMaxBytes = limits?.l("upload_max_bytes")?.takeIf { it > 0L } ?: DEFAULT_UPLOAD_MAX_BYTES,
                localFolderName = limits?.s("local_folder") ?: "MotionSalt_Input",
            )
        }
    }
}

data class ColabInputFile(
    val name: String,
    val sizeBytes: Long,
    val modifiedAt: Double,
    val ageS: Double,
    val settled: Boolean,
    val inUse: Boolean,
)

data class ColabFilesListing(
    val folder: String,
    val path: String?,
    val files: List<ColabInputFile>,
    val diskFreeGb: Double,
    val totalBytes: Long,
    val maxUploadBytes: Long?,
) {
    companion object {
        fun parse(r: JSONObject): ColabFilesListing = ColabFilesListing(
            folder = r.s("folder") ?: "MotionSalt_Input",
            path = r.s("path"),
            files = r.a("files").map { f ->
                ColabInputFile(
                    name = f.s("name").orEmpty(),
                    sizeBytes = f.l("size_bytes") ?: 0L,
                    modifiedAt = f.d("modified_at") ?: 0.0,
                    ageS = f.d("age_s") ?: 0.0,
                    settled = f.optBoolean("settled", true),
                    inUse = f.optBoolean("in_use", false),
                )
            },
            diskFreeGb = r.d("disk_free_gb") ?: 0.0,
            totalBytes = r.l("total_bytes") ?: 0L,
            maxUploadBytes = r.l("max_upload_bytes"),
        )
    }
}

sealed interface UploadSizeCheck {
    data object Allowed : UploadSizeCheck
    data class TooLarge(val sizeBytes: Long, val maxBytes: Long) : UploadSizeCheck
}

object UploadPolicy {
    fun effectiveMaxBytes(caps: Capabilities?): Long =
        caps?.uploadMaxBytes?.takeIf { it > 0L } ?: DEFAULT_UPLOAD_MAX_BYTES

    fun checkSize(sizeBytes: Long?, maxBytes: Long): UploadSizeCheck =
        if (sizeBytes != null && sizeBytes > 0L && maxBytes > 0L && sizeBytes > maxBytes) {
            UploadSizeCheck.TooLarge(sizeBytes, maxBytes)
        } else {
            UploadSizeCheck.Allowed
        }
}

/** Liveness shown to the user. Never exposes raw log text. */
enum class Liveness(val label: String) { Live("Live"), Quiet("Quiet"), Stalled("Stalled"), Offline("Offline"), Idle("Idle");
    companion object {
        fun from(watchdog: String?, reachable: Boolean): Liveness = when {
            !reachable -> Offline
            watchdog == "dead" -> Offline
            watchdog == "stalled" -> Stalled
            watchdog == "quiet" -> Quiet
            watchdog == "working" -> Live
            else -> Idle
        }
        fun sentence(watchdog: String?, sinceS: Double?): String = when (watchdog) {
            "working" -> "Working" + (sinceS?.let { " · ${it.toInt()}s since last output" } ?: "")
            "quiet" -> "Still working (quiet for ${(sinceS ?: 0.0).toInt()}s)"
            "stalled" -> "No activity for ${(sinceS ?: 0.0).toInt()}s. You can retry this step."
            "dead" -> "Colab worker stopped"
            else -> "Waiting"
        }
    }
}
