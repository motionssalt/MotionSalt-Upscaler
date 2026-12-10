package com.motionsalt.upscaler.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.motionsalt.core.Capabilities
import com.motionsalt.core.ColabFilesListing
import com.motionsalt.core.DEFAULT_UPLOAD_MAX_BYTES
import com.motionsalt.core.Job
import com.motionsalt.core.PresetCodec
import com.motionsalt.core.PresetImportResult
import com.motionsalt.core.PreviewFlow
import com.motionsalt.core.PreviewState
import com.motionsalt.core.Settings
import com.motionsalt.core.Source
import com.motionsalt.core.UploadPolicy
import com.motionsalt.core.UploadSizeCheck
import java.io.InputStream
import com.motionsalt.upscaler.Api
import com.motionsalt.upscaler.ApiFailure
import com.motionsalt.upscaler.AppBackend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlinx.coroutines.Job as CoJob

sealed interface Loadable<out T> {
    data object Loading : Loadable<Nothing>
    data class Ready<T>(val value: T) : Loadable<T>
    data class Failed(val message: String) : Loadable<Nothing>
}

/** Everything the New job screen shows. [params] is replaced (never mutated) so Compose sees every change. */
data class WorkState(
    val caps: Loadable<Capabilities> = Loadable.Loading,
    val params: JSONObject = JSONObject(),
    val url: String = "",
    val source: Source? = null,
    val sourceBusy: Boolean = false,
    val sourceError: String? = null,
    val uploading: Boolean = false,
    val uploadName: String? = null,
    val uploadSent: Long = 0L,
    val uploadTotal: Long? = null,
    val uploadTooLarge: Boolean = false,
    val uploadTooLargeBytes: Long? = null,
    val uploadMaxBytes: Long = DEFAULT_UPLOAD_MAX_BYTES,
    val colabFiles: Loadable<ColabFilesListing>? = null,
    val t: Double = 0.0,
    val frame: ByteArray? = null,
    val frameLoading: Boolean = false,
    val frameError: String? = null,
    val preview: PreviewState = PreviewState.Idle,
    val starting: Boolean = false,
    val startError: String? = null,
    val userPresets: List<String> = emptyList(),
    val pendingPresetImport: PresetImportResult? = null,
) {
    val sourceReady get() = source?.state == "ready" && source.meta != null
}

/** Owns the draft job: link, source, frame, preview, settings, presets. Not persisted except presets and the last settings. */
object Workspace {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(WorkState())
    val state: StateFlow<WorkState> = _state
    private var sourceJob: CoJob? = null
    private var frameJob: CoJob? = null
    private var previewJob: CoJob? = null
    private const val SAVED = "settings_last"
    private const val PRESETS = "presets_v1"

    private fun pair() = SessionRepository.state.value.pairing
    private fun sp() = SessionRepository.prefs.sp

    fun reset() { sourceJob?.cancel(); frameJob?.cancel(); previewJob?.cancel(); _state.value = WorkState() }

    fun setUrl(v: String) { _state.update { it.copy(url = v, sourceError = null, uploadTooLarge = false) } }

    fun dismissUploadTooLarge() { _state.update { it.copy(uploadTooLarge = false, uploadTooLargeBytes = null) } }

    fun loadCaps() {
        val p = pair() ?: return
        if (_state.value.caps is Loadable.Ready) return
        _state.update { it.copy(caps = Loadable.Loading) }
        scope.launch {
            try {
                val caps = Capabilities.parse(Api.call(p, "/capabilities"))
                val merged = runCatching { Settings.merge(caps.defaults(), JSONObject(sp().getString(SAVED, "{}") ?: "{}")) }.getOrElse { caps.defaults() }
                _state.update { it.copy(caps = Loadable.Ready(caps), params = merged, userPresets = presetNames()) }
            } catch (e: CancellationException) { throw e } catch (e: ApiFailure) {
                _state.update { it.copy(caps = Loadable.Failed(e.message.orEmpty())) }
            }
        }
    }

    fun retryCaps() { _state.update { it.copy(caps = Loadable.Loading) }; loadCaps() }

    fun setParam(key: String, value: Any) {
        val next = JSONObject(_state.value.params.toString()).put(key, value)
        _state.update { it.copy(params = next) }
        sp().edit().putString(SAVED, next.toString()).apply()
    }

    fun resetParams() {
        val caps = (_state.value.caps as? Loadable.Ready)?.value ?: return
        val d = caps.defaults()
        _state.update { it.copy(params = d) }
        sp().edit().putString(SAVED, d.toString()).apply()
    }

    // ---- source -------------------------------------------------------------------------------------------------
    fun loadSource() {
        val p = pair() ?: return
        val url = _state.value.url.trim()
        if (url.isBlank()) return
        sourceJob?.cancel(); frameJob?.cancel(); previewJob?.cancel()
        _state.update { it.copy(sourceBusy = true, sourceError = null, source = null, frame = null, preview = PreviewState.Idle, t = 0.0) }
        sourceJob = scope.launch {
            try {
                var s = Source.parse(Api.call(p, "/sources", "POST", JSONObject().put("url", url)))
                _state.update { it.copy(source = s) }
                var misses = 0
                while (s.state != "ready" && s.state != "failed") {
                    delay(900)
                    s = try { Source.parse(Api.call(p, "/sources/${s.id}")).also { misses = 0 } } catch (e: ApiFailure) { if (++misses > 6) throw e else s }
                    _state.update { it.copy(source = s) }
                }
                if (s.state == "failed") _state.update { it.copy(sourceBusy = false, sourceError = s.error ?: "The link could not be loaded.", source = null) }
                else { _state.update { it.copy(sourceBusy = false) }; loadFrame(0.0) }
            } catch (e: CancellationException) { throw e } catch (e: ApiFailure) {
                _state.update { it.copy(sourceBusy = false, sourceError = e.message, source = null) }
            }
        }
    }

    fun clearSource() {
        val p = pair(); val id = _state.value.source?.id
        sourceJob?.cancel(); frameJob?.cancel(); previewJob?.cancel()
        _state.update {
            it.copy(
                source = null, sourceBusy = false, sourceError = null,
                uploading = false, uploadName = null, uploadSent = 0L, uploadTotal = null,
                uploadTooLarge = false, uploadTooLargeBytes = null,
                frame = null, preview = PreviewState.Idle, t = 0.0,
            )
        }
        if (p != null && id != null) scope.launch { runCatching { Api.call(p, "/sources/$id", "DELETE") } }
    }

    fun uploadFromUri(context: Context, uri: Uri) {
        val appCtx = context.applicationContext
        sourceJob?.cancel(); frameJob?.cancel(); previewJob?.cancel()
        sourceJob = scope.launch {
            val info = kotlinx.coroutines.withContext(Dispatchers.IO) { resolvePickedFile(appCtx, uri) }
            if (info == null) {
                _state.update { it.copy(sourceBusy = false, uploading = false, sourceError = "Could not read that file.") }
                return@launch
            }
            startUpload(info.name, info.sizeBytes, info.mime) {
                appCtx.contentResolver.openInputStream(uri) ?: throw ApiFailure("Could not open that file.")
            }
        }
    }

    internal fun uploadPickedForTest(
        name: String,
        sizeBytes: Long?,
        mime: String?,
        openStream: () -> InputStream,
    ) {
        sourceJob?.cancel(); frameJob?.cancel(); previewJob?.cancel()
        sourceJob = scope.launch { startUpload(name, sizeBytes, mime, openStream) }
    }

    private suspend fun startUpload(
        name: String,
        sizeBytes: Long?,
        mime: String?,
        openStream: () -> InputStream,
    ) {
        val p = pair() ?: return
        val caps = (_state.value.caps as? Loadable.Ready)?.value
        val maxBytes = UploadPolicy.effectiveMaxBytes(caps)
        when (val check = UploadPolicy.checkSize(sizeBytes, maxBytes)) {
            is UploadSizeCheck.TooLarge -> {
                _state.update {
                    it.copy(
                        sourceBusy = false, uploading = false, source = null, sourceError = null,
                        uploadTooLarge = true, uploadTooLargeBytes = check.sizeBytes, uploadMaxBytes = check.maxBytes,
                        frame = null, preview = PreviewState.Idle, t = 0.0,
                    )
                }
                return
            }
            UploadSizeCheck.Allowed -> Unit
        }
        _state.update {
            it.copy(
                sourceBusy = true, uploading = true, uploadName = name,
                uploadSent = 0L, uploadTotal = sizeBytes, uploadTooLarge = false, uploadTooLargeBytes = null,
                uploadMaxBytes = maxBytes, sourceError = null, source = null,
                frame = null, preview = PreviewState.Idle, t = 0.0,
            )
        }
        try {
            val ready = Api.uploadSource(p, name, sizeBytes, mime, openStream) { sent, total ->
                _state.update { st -> st.copy(uploadSent = sent, uploadTotal = total) }
            }
            _state.update {
                it.copy(
                    source = ready, sourceBusy = false, uploading = false,
                    uploadName = null, uploadSent = 0L, uploadTotal = null,
                )
            }
            if (ready.state == "ready") loadFrame(0.0)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiFailure) {
            _state.update {
                it.copy(
                    sourceBusy = false, uploading = false, uploadName = null, uploadSent = 0L, uploadTotal = null,
                    source = null,
                    uploadTooLarge = e.tooLarge,
                    uploadTooLargeBytes = if (e.tooLarge) sizeBytes else null,
                    uploadMaxBytes = maxBytes,
                    sourceError = if (e.tooLarge) null else e.message,
                )
            }
        }
    }

    fun loadColabFiles() {
        val p = pair() ?: return
        _state.update { it.copy(colabFiles = Loadable.Loading) }
        scope.launch {
            try {
                val listing = Api.listColabFiles(p)
                _state.update { it.copy(colabFiles = Loadable.Ready(listing)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiFailure) {
                _state.update { it.copy(colabFiles = Loadable.Failed(e.message.orEmpty())) }
            }
        }
    }

    fun pickColabFile(name: String) {
        val p = pair() ?: return
        sourceJob?.cancel(); frameJob?.cancel(); previewJob?.cancel()
        _state.update {
            it.copy(
                sourceBusy = true, uploading = false, uploadTooLarge = false,
                sourceError = null, source = null, frame = null, preview = PreviewState.Idle, t = 0.0,
            )
        }
        sourceJob = scope.launch {
            try {
                var s = Api.addLocalSource(p, name)
                _state.update { it.copy(source = s) }
                var misses = 0
                while (s.state != "ready" && s.state != "failed") {
                    delay(600)
                    s = try { Source.parse(Api.call(p, "/sources/${s.id}")).also { misses = 0 } } catch (e: ApiFailure) { if (++misses > 6) throw e else s }
                    _state.update { it.copy(source = s) }
                }
                if (s.state == "failed") _state.update { it.copy(sourceBusy = false, sourceError = s.error ?: "Could not read that file from Colab.", source = null) }
                else { _state.update { it.copy(sourceBusy = false) }; loadFrame(0.0) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiFailure) {
                _state.update { it.copy(sourceBusy = false, sourceError = e.message, source = null) }
            }
        }
    }

    fun deleteColabFile(name: String) {
        val p = pair() ?: return
        scope.launch {
            runCatching { Api.deleteColabFile(p, name) }
            loadColabFiles()
        }
    }

    private data class PickedFile(val name: String, val sizeBytes: Long?, val mime: String?)

    private fun resolvePickedFile(context: Context, uri: Uri): PickedFile? {
        val cr = context.contentResolver
        var name: String? = null
        var size: Long? = null
        runCatching {
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val si = c.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                    if (si >= 0 && !c.isNull(si)) size = c.getLong(si).takeIf { it >= 0L }
                }
            }
        }
        if (size == null) {
            runCatching { cr.openAssetFileDescriptor(uri, "r")?.use { fd -> size = fd.length.takeIf { it >= 0L } } }
        }
        val cleanName = (name?.takeIf { it.isNotBlank() } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "video.mp4").trim()
        val mime = runCatching { cr.getType(uri) }.getOrNull()
        return PickedFile(cleanName, size, mime)
    }

    /** Frame thumbnail at [t]; a newer request cancels the previous one so dragging the scrubber never queues. */
    fun loadFrame(t: Double) {
        val p = pair() ?: return
        val s = _state.value.source ?: return
        _state.update { it.copy(t = t, frameLoading = true, frameError = null, preview = PreviewState.Idle) }
        frameJob?.cancel()
        frameJob = scope.launch {
            delay(180)
            try {
                val bytes = Api.bytes(p, "/sources/${s.id}/frame?t=${"%.3f".format(java.util.Locale.US, t)}&w=960")
                _state.update { it.copy(frame = bytes, frameLoading = false) }
            } catch (e: CancellationException) { throw e } catch (e: ApiFailure) {
                _state.update { it.copy(frameLoading = false, frameError = e.message) }
            }
        }
    }

    // ---- preview ------------------------------------------------------------------------------------------------
    fun preview() {
        val p = pair() ?: return
        val st = _state.value
        val s = st.source ?: return
        previewJob?.cancel()
        previewJob = scope.launch { PreviewFlow.run(AppBackend(p), s.id, st.t, st.params) { ps -> _state.update { it.copy(preview = ps) } } }
    }

    fun clearPreview() { previewJob?.cancel(); _state.update { it.copy(preview = PreviewState.Idle) } }

    // ---- job ----------------------------------------------------------------------------------------------------
    /** Starts the job and reports its id (or the failure text) once. */
    fun startJob(done: (String?) -> Unit) {
        val p = pair() ?: return
        val st = _state.value
        val s = st.source ?: return
        _state.update { it.copy(starting = true, startError = null) }
        scope.launch {
            try {
                val job = Job.parse(Api.call(p, "/jobs", "POST", JSONObject().put("source_id", s.id).put("params", st.params)))
                SessionRepository.kick()
                _state.update { it.copy(starting = false) }
                done(job.id)
            } catch (e: CancellationException) { throw e } catch (e: ApiFailure) {
                _state.update { it.copy(starting = false, startError = e.message) }
                done(null)
            }
        }
    }

    // ---- presets ------------------------------------------------------------------------------------------------
    private fun presetMap(): JSONObject = runCatching { JSONObject(sp().getString(PRESETS, "{}") ?: "{}") }.getOrDefault(JSONObject())
    private fun presetNames(): List<String> = presetMap().keys().asSequence().toList().sorted()
    private fun savePresets(m: JSONObject) { sp().edit().putString(PRESETS, m.toString()).apply(); _state.update { it.copy(userPresets = presetNames()) } }

    fun savePreset(name: String) { val n = name.trim().take(40); if (n.isNotEmpty()) savePresets(presetMap().put(n, JSONObject(_state.value.params.toString()))) }
    fun deletePreset(name: String) { savePresets(presetMap().apply { remove(name) }) }
    fun renamePreset(old: String, new: String) {
        val n = new.trim().take(40); if (n.isEmpty() || n == old) return
        val m = presetMap(); val v = m.optJSONObject(old) ?: return
        m.remove(old); m.put(n, v); savePresets(m)
    }
    fun applyPreset(name: String) {
        val caps = (_state.value.caps as? Loadable.Ready)?.value ?: return
        val saved = presetMap().optJSONObject(name) ?: return
        val merged = Settings.merge(caps.defaults(), saved)
        _state.update { it.copy(params = merged) }
        sp().edit().putString(SAVED, merged.toString()).apply()
    }

    fun exportPresetJson(name: String, savedPresetName: String? = null): String {
        val caps = (_state.value.caps as? Loadable.Ready)?.value
        val source = if (savedPresetName != null) presetMap().optJSONObject(savedPresetName) ?: _state.value.params else _state.value.params
        return PresetCodec.exportJson(
            name = name,
            params = source,
            appVersion = com.motionsalt.upscaler.BuildConfig.VERSION_NAME,
            controls = caps?.controls.orEmpty(),
        )
    }

    fun stageImportUri(context: Context, uri: Uri) {
        val appCtx = context.applicationContext
        scope.launch {
            val bytes = kotlinx.coroutines.withContext(Dispatchers.IO) { PresetStorage.readPresetBytes(appCtx, uri) }
            if (bytes == null) {
                _state.update { it.copy(pendingPresetImport = PresetImportResult.Error("Could not read that preset file.")) }
            } else {
                stageImportBytes(bytes)
            }
        }
    }

    fun stageImportBytes(bytes: ByteArray) {
        val caps = (_state.value.caps as? Loadable.Ready)?.value
        val current = if (caps != null || _state.value.params.length() > 0) _state.value.params else null
        val res = PresetCodec.parseAndValidate(
            rawBytes = bytes,
            controls = caps?.controls.orEmpty(),
            currentParams = current,
        )
        _state.update { it.copy(pendingPresetImport = res) }
    }

    fun dismissPresetImport() {
        _state.update { it.copy(pendingPresetImport = null) }
    }

    fun confirmImportPreset(nameOverride: String? = null, applyNow: Boolean = true): String? {
        val valid = (_state.value.pendingPresetImport as? PresetImportResult.Valid)?.preset ?: return null
        val finalName = PresetCodec.sanitizeName(nameOverride ?: valid.name, "Imported preset")
        val nextMap = presetMap().put(finalName, JSONObject(valid.settings.toString()))
        sp().edit().putString(PRESETS, nextMap.toString()).apply()
        val caps = (_state.value.caps as? Loadable.Ready)?.value
        val nextParams = if (applyNow) {
            if (caps != null) Settings.merge(caps.defaults(), valid.settings)
            else Settings.merge(_state.value.params, valid.settings).let { m ->
                JSONObject(m.toString()).also { out ->
                    valid.settings.keys().forEach { k -> out.put(k, valid.settings.get(k)) }
                }
            }
        } else {
            _state.value.params
        }
        if (applyNow) {
            sp().edit().putString(SAVED, nextParams.toString()).apply()
        }
        _state.update {
            it.copy(
                userPresets = presetNames(),
                params = nextParams,
                pendingPresetImport = null,
            )
        }
        return finalName
    }
}
