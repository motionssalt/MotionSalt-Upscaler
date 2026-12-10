package com.motionsalt.core

import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ProtocolTest {
    val root = File(System.getProperty("repo"))
    @Test fun sharedVectors() {
        val v = JSONObject(root.resolve("backend/tests/vectors/connection_codes.json").readText())
        val valid=v.getJSONArray("valid")
        for(i in 0 until valid.length()) {
            val item=valid.getJSONObject(i)
            assertEquals(item.getString("name"), Pairing(item.getString("url"),item.getString("token"),item.getString("id"),if(item.has("rv")) item.getString("rv") else null),Protocol.parse(item.getString("input")))
        }
        val invalid=v.getJSONArray("invalid")
        for(i in 0 until invalid.length()) {
            val item=invalid.getJSONObject(i)
            assertTrue(item.getString("name"), runCatching{Protocol.parse(item.getString("input"))}.isFailure)
        }
    }
    @Test fun notebookLinkMatchesRepository() { assertTrue(root.resolve(COLAB_NOTEBOOK.substringAfter("/blob/main/")).isFile) }
    @Test fun compareVersions() {
        assertNull(Protocol.compatibility("1.99.0", "1.0.4", "1.0.10"))
        assertTrue(Protocol.compatibility("2.0.0", "1.0.4", "1.0.10")!!.contains("mismatch"))
        assertTrue(Protocol.compatibility("1.0.0", "1.0.10", "1.0.4")!!.contains("Update"))
    }
}
