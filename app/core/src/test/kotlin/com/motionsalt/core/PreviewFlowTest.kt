package com.motionsalt.core

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

private class Fake(val states: List<String>, val failImage: Boolean = false, val failBefore: Boolean = false) : Backend {
    var polls = 0; val paths = mutableListOf<String>(); var postBody: JSONObject? = null
    override suspend fun json(path: String, method: String, body: JSONObject?): JSONObject {
        paths += "$method $path"
        if (method == "POST") { postBody = body; return JSONObject().put("id", "p1").put("state", "queued") }
        val st = states[minOf(polls++, states.lastIndex)]
        return JSONObject().put("id", "p1").put("state", st).put("width", 3840).put("height", 2160).put("timings", JSONObject().put("total_s", 2.5))
            .apply { if (st == "failed") put("error", JSONObject().put("code", "x").put("message", "Out of memory on the GPU")) }
    }
    override suspend fun bytes(path: String): ByteArray {
        paths += "GET $path"
        if (failImage && path.contains("/image")) throw RuntimeException("HTTP 500")
        if (failBefore && path.contains("/before")) throw RuntimeException("HTTP 500")
        return byteArrayOf(1, 2, 3)
    }
}

class PreviewFlowTest {
    private fun run(f: Fake): List<PreviewState> { val out = mutableListOf<PreviewState>(); runBlocking { PreviewFlow.run(f, "s1", 1.5, JSONObject().put("scale", 2), pollMs = 1) { out += it } }; return out }

    @Test fun imageReachesTheStateHolderAsBoundedJpeg() {
        val f = Fake(listOf("queued", "running", "done"))
        val out = run(f)
        val ready = out.last() as PreviewState.Ready
        assertArrayEquals(byteArrayOf(1, 2, 3), ready.after)
        assertNotNull(ready.before)
        assertTrue(f.paths.contains("GET /previews/p1/image?w=1600&fmt=jpeg"))
        assertTrue(f.paths.contains("GET /previews/p1/before?w=1600&fmt=jpeg"))
        assertEquals(1.5, f.postBody!!.getDouble("t"), 0.0)
        assertEquals(listOf("queued", "running", "fetching"), out.filterIsInstance<PreviewState.Working>().map { it.step }.distinct())
    }
    @Test fun failedPreviewShowsTheServerMessageNotNothing() {
        val last = run(Fake(listOf("running", "failed"))).last() as PreviewState.Failed
        assertEquals("Out of memory on the GPU", last.message)
    }
    @Test fun missingAfterImageIsAnErrorNotABlankScreen() {
        assertTrue(run(Fake(listOf("done"), failImage = true)).last() is PreviewState.Failed)
    }
    @Test fun missingBeforeImageStillShowsTheResult() {
        val last = run(Fake(listOf("done"), failBefore = true)).last() as PreviewState.Ready
        assertNull(last.before)
    }
    @Test fun sampleSizeBoundsHugeFrames() {
        assertEquals(1, ImageBounds.sampleSize(1920, 1080))
        assertEquals(2, ImageBounds.sampleSize(4096, 2160))
        assertEquals(4, ImageBounds.sampleSize(8192, 4320))
        assertEquals(4, ImageBounds.sampleSize(7680, 4320))
        assertEquals(2, ImageBounds.sampleSize(2049, 1080))
    }
}
