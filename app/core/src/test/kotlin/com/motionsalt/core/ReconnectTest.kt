package com.motionsalt.core

import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ReconnectTest {
    private val here = "https://a.example"
    private fun answer(url: String = here, silent: Long = 20, diag: String = """{"busy":true}""") = RvAnswer(url, silent, JSONObject(diag))

    @Test fun sharedVerdictVectors() {
        val v = JSONArray(File(System.getProperty("repo")).resolve("backend/tests/vectors/verdicts.json").readText())
        for (i in 0 until v.length()) {
            val c = v.getJSONObject(i)
            assertEquals(c.getString("name"), c.getString("verdict"), classify(c.optJSONObject("diag"), c.getLong("silent_s")).name)
        }
    }
    @Test fun addressChangeSwitches() = assertEquals(Step.Switch("https://b.example"), ReconnectPolicy.decide(here, answer("https://b.example"), 10))
    @Test fun sameAddressWithHeartbeatNeverEnds() = assertEquals(Step.Retry, ReconnectPolicy.decide(here, answer(), 3600))
    @Test fun workerDownOrTokenMismatchWaitsSeveralMinutes() {
        assertEquals(Step.Retry, ReconnectPolicy.decide(here, null, GIVE_UP_UNKNOWN_S - 1))
        assertEquals(Step.End, ReconnectPolicy.decide(here, null, GIVE_UP_UNKNOWN_S))
    }
    @Test fun silentSessionEnds() {
        assertEquals(Step.Retry, ReconnectPolicy.decide(here, answer(silent = 200), 100))
        assertEquals(Step.End, ReconnectPolicy.decide(here, answer(silent = 301), 100))
    }
    @Test fun lastWordsEndAtOnce() = assertEquals(Step.End, ReconnectPolicy.decide(here, answer(diag = """{"final":true,"reason":"sigterm"}"""), 5))
    @Test fun codeRoundTripKeepsRendezvous() {
        val p = Pairing(here, "t".repeat(20), "abc123", "https://rv.example")
        assertEquals(p, Protocol.parse(Protocol.encode(p)))
        assertNull(Protocol.parse(Protocol.encode(p.copy(rv = null))).rv)
    }
}
