package com.motionsalt.upscaler.data

import com.motionsalt.core.TempLink
import com.motionsalt.upscaler.Api
import com.motionsalt.upscaler.ApiFailure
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

/** Job controls and the optional temp link. Everything reports through callbacks or flows; nothing throws into the UI. */
object JobActions {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _temp = MutableStateFlow<Map<String, TempLink>>(emptyMap())
    val temp: StateFlow<Map<String, TempLink>> = _temp
    private val polls = HashMap<String, CoJob>()
    private fun pair() = SessionRepository.state.value.pairing

    /** [action] is cancel, pause or resume. [done] gets null on success or the failure text. */
    fun act(id: String, action: String, done: (String?) -> Unit = {}) {
        val p = pair() ?: return done("Not connected.")
        scope.launch {
            try { Api.call(p, "/jobs/$id/$action", "POST"); SessionRepository.kick(); done(null) }
            catch (e: CancellationException) { throw e } catch (e: ApiFailure) { done(e.message) }
        }
    }

    fun delete(id: String, done: (String?) -> Unit = {}) {
        val p = pair() ?: return done("Not connected.")
        scope.launch {
            try { Api.call(p, "/jobs/$id", "DELETE"); SessionRepository.kick(); done(null) }
            catch (e: CancellationException) { throw e } catch (e: ApiFailure) { done(e.message) }
        }
    }

    /** Reads an existing link (if the backend already made one) without creating anything. */
    fun loadTemp(id: String) {
        val p = pair() ?: return
        if (_temp.value[id] != null) return
        scope.launch {
            val t = try { TempLink.parse(Api.call(p, "/jobs/$id/temp-link")) } catch (e: CancellationException) { throw e } catch (e: ApiFailure) { TempLink.idle }
            _temp.update { it + (id to t) }
            if (t.state == "uploading") poll(id)
        }
    }

    fun createTemp(id: String, force: Boolean = false) {
        val p = pair() ?: return
        _temp.update { it + (id to TempLink("uploading", null, 0.0, null, null, null, null)) }
        scope.launch {
            try {
                val t = TempLink.parse(Api.call(p, "/jobs/$id/temp-link", "POST", JSONObject().put("force", force)))
                _temp.update { it + (id to t) }
                if (t.state == "uploading" || t.state == "idle") poll(id)
            } catch (e: CancellationException) { throw e } catch (e: ApiFailure) {
                _temp.update { it + (id to TempLink("failed", null, null, null, null, null, e.message)) }
            }
        }
    }

    private fun poll(id: String) {
        val p = pair() ?: return
        polls[id]?.cancel()
        polls[id] = scope.launch {
            var misses = 0
            while (true) {
                delay(1500)
                try {
                    val t = TempLink.parse(Api.call(p, "/jobs/$id/temp-link")); misses = 0
                    _temp.update { it + (id to t) }
                    if (t.state == "ready" || t.state == "failed") return@launch
                } catch (e: CancellationException) { throw e } catch (e: ApiFailure) {
                    if (++misses > 8) { _temp.update { it + (id to TempLink("failed", null, null, null, null, null, e.message)) }; return@launch }
                }
            }
        }
    }
}
