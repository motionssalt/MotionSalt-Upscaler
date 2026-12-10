package com.motionsalt.core

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class DiagnosticsReportTest {
    private val token = "tok_ABCDEF1234567890abcdef"
    private val code = "MSU1.eyJ2IjoxLCJ1cmwiOiJodHRwczovL2FiYy10cnljbG91ZGZsYXJlLmNvbSJ9"

    @Test fun redactionRemovesSecretsAddressesAndPaths() {
        val raw = "token=$token code=$code at https://quiet-fox-123.trycloudflare.com/api/v1/x host quiet-fox-123.trycloudflare.com file /content/outputs/ab/out.mkv " +
            "blob ABCDEFGHIJKLMNOPQRSTUVWXYZabcdef0123456789"
        val out = Redaction.apply(raw, listOf(token))
        for (bad in listOf(token, "MSU1.", "trycloudflare", "/content/outputs", "ABCDEFGHIJKLMNOPQRSTUVWXYZ")) assertFalse("$bad leaked: $out", out.contains(bad))
        assertTrue(out.contains("out.mkv"))
    }

    @Test fun reportHasTheVerdictTheLastSecondsAndNoSecrets() {
        val samples = (1L..120L).map { sample(it, rx = 1_700_000_000_000 + it * 1000, log = if (it == 120L) listOf("engine: frame 5 at https://x.trycloudflare.com/") else emptyList(), exc = if (it == 50L) "boom $token" else null) }
        val verdict = LossVerdicts.decide(samples)
        val diag = JSONObject("""{"tunnel":{"alive":true},"url":"https://x.trycloudflare.com","note":"$token"}""")
        val r = DiagnosticsReport.build("1.2.99", "Android 14", verdict, samples, 1_700_000_130_000, diag, listOf(token, code))
        assertTrue(r.contains("Verdict: " + LossVerdicts.T_HEALTHY)); assertTrue(r.contains("App 1.2.99 (Android 14)"))
        assertTrue(r.contains("Last 30 seconds")); assertTrue(r.contains("Earlier, one line per 15 seconds")); assertTrue(r.contains("Last error: boom"))
        for (bad in listOf(token, code, "MSU1.", "trycloudflare")) assertFalse("$bad leaked", r.contains(bad))
        val perSecond = r.substringAfter("Last 30 seconds").substringBefore("Earlier").lines().count { it.contains(" up=") }
        assertEquals(30, perSecond)
    }

    @Test fun reportWithoutVitalsSaysSo() {
        val r = DiagnosticsReport.build("1.2.99", "Android 14", null, emptyList(), 1000)
        assertTrue(r.contains("No one-second vitals")); assertTrue(r.contains("Verdict: unknown"))
    }

    @Test fun reportStaysSmall() {
        val samples = (1L..900L).map { sample(it) }
        assertTrue(DiagnosticsReport.build("1.2.99", "Android 14", null, samples, 1_000_000).length < 40_000)
    }
}
