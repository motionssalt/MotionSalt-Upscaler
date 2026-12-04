package com.motionsalt.core

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

/** The only thing the preview flow needs from the network; the app implements it with OkHttp, tests with a fake. */
interface Backend {
    suspend fun json(path: String, method: String = "GET", body: JSONObject? = null): JSONObject
    suspend fun bytes(path: String): ByteArray
}

/** A failure with text that is safe to show. [retryable] decides whether the UI offers "Try again". */
class FlowFailure(message: String, val retryable: Boolean = true) : RuntimeException(message)

sealed interface PreviewState {
    data object Idle : PreviewState
    /** [step] is one of queued, running, fetching so the UI can word the wait. */
    data class Working(val step: String) : PreviewState
    data class Ready(val info: Preview, val after: ByteArray, val before: ByteArray?) : PreviewState
    data class Failed(val message: String, val retryable: Boolean) : PreviewState
}

/**
 * Preview of one frame: POST /sources/{id}/preview, poll /previews/{pid}, then fetch the two images as bounded 8-bit JPEGs
 * (`?w=1600&fmt=jpeg`). Old notebooks ignore the query and return the 16-bit PNG; the app decodes that with a bounded sample size.
 * Root cause of the old invisible preview: see docs/FINDINGS.md "U6 preview bug".
 */
object PreviewFlow {
    const val IMAGE_QUERY = "?w=1600&fmt=jpeg"

    suspend fun run(
        b: Backend, sourceId: String, t: Double, params: JSONObject, pollMs: Long = 700, timeoutMs: Long = 240_000,
        onState: (PreviewState) -> Unit,
    ) {
        try {
            onState(PreviewState.Working("queued"))
            val created = Preview.parse(b.json("/sources/$sourceId/preview", "POST", JSONObject().put("t", t).put("params", params)))
            var info = created
            withTimeout(timeoutMs) {
                while (info.state != "done") {
                    if (info.state == "failed") throw FlowFailure(info.error ?: "The preview could not be rendered.")
                    onState(PreviewState.Working(if (info.state == "running") "running" else "queued"))
                    delay(pollMs)
                    info = Preview.parse(b.json("/previews/${created.id}"))
                }
            }
            onState(PreviewState.Working("fetching"))
            val after = fetch(b, "/previews/${created.id}/image$IMAGE_QUERY") ?: throw FlowFailure("The preview image was empty.")
            val before = fetch(b, "/previews/${created.id}/before$IMAGE_QUERY")
            onState(PreviewState.Ready(info, after, before))
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            onState(PreviewState.Failed("The preview took too long. Colab may be busy; try again.", true))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: FlowFailure) {
            onState(PreviewState.Failed(e.message.orEmpty(), e.retryable))
        } catch (e: Exception) {
            onState(PreviewState.Failed(e.message?.takeIf { it.isNotBlank() } ?: "The preview failed.", true))
        }
    }

    /** The "before" image is optional: its failure must not hide the "after" image. */
    private suspend fun fetch(b: Backend, path: String): ByteArray? = try { b.bytes(path).takeIf { it.isNotEmpty() } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
}

/** Smallest power-of-two reduction that bounds the longest decoded side. */
object ImageBounds {
    fun sampleSize(width: Int, height: Int, maxSide: Int = 2048): Int {
        var s = 1
        val longest = maxOf(width, height).toLong().coerceAtLeast(1)
        val cap = maxSide.coerceAtLeast(2)
        while ((longest + s - 1) / s > cap) s *= 2
        return s
    }
}
