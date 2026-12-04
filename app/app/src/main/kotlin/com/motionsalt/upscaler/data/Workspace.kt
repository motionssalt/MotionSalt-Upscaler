package com.motionsalt.upscaler.data

import com.motionsalt.core.Capabilities
import com.motionsalt.core.Job
import com.motionsalt.core.PreviewFlow
import com.motionsalt.core.PreviewState
import com.motionsalt.core.Settings
import com.motionsalt.core.Source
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
    val t: Double = 0.0,
    val frame: ByteArray? = null,
    val frameLoading: Boolean = false,
    val frameError: String? = null,
    val preview: PreviewState = PreviewState.Idle,
    val starting: Boolean = false,
    val startError: String? = null,
    val userPresets: List<String> = emptyList(),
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

    fun setUrl(v: String) { _state.update { it.copy(url = v, sourceError = null) } }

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
        _state.update { it.copy(source = null, sourceBusy = false, sourceError = null, frame = null, preview = PreviewState.Idle, t = 0.0) }
        if (p != null && id != null) scope.launch { runCatching { Api.call(p, "/sources/$id", "DELETE") } }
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
}
