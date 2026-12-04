package com.motionsalt.upscaler.data

import com.motionsalt.core.SelfTestStatus
import com.motionsalt.upscaler.Api
import com.motionsalt.upscaler.ApiFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job as CoJob

data class SelfTestUi(val status: SelfTestStatus? = null, val starting: Boolean = false, val error: String? = null)

object SelfTestRunner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _ui = MutableStateFlow(SelfTestUi())
    val ui: StateFlow<SelfTestUi> = _ui
    private var job: CoJob? = null

    fun start() {
        val p = SessionRepository.state.value.pairing ?: return
        job?.cancel()
        _ui.value = SelfTestUi(starting = true)
        job = scope.launch {
            try {
                Api.call(p, "/selftest", "POST")
                var misses = 0
                while (true) {
                    val st = try { SelfTestStatus.parse(Api.call(p, "/selftest")).also { misses = 0 } } catch (e: ApiFailure) { if (++misses > 6) throw e else null }
                    if (st != null) { _ui.value = SelfTestUi(status = st); if (st.finished) return@launch }
                    delay(1200)
                }
            } catch (e: CancellationException) { throw e } catch (e: ApiFailure) {
                _ui.value = SelfTestUi(error = e.message)
            }
        }
    }
}
