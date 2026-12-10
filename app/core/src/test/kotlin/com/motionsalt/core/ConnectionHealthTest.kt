package com.motionsalt.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ConnectionHealthTest {
    @Test fun liveWithNormalJitterStaysLive() {
        val m = ConnectionHealthMonitor()
        assertEquals(LinkState.Live, m.evaluate(lastUpdateMs = 1_000, nowMs = 3_000, rttMs = 450, failures = 0))
        // Normal poll/WS jitter (7s stale, 3.2s RTT spike < 4.5s) does not flicker into Slow.
        assertEquals(LinkState.Live, m.evaluate(lastUpdateMs = 1_000, nowMs = 8_000, rttMs = 3_200, failures = 0))
    }

    @Test fun slowHysteresisPreventsRttAndStaleFlicker() {
        val m = ConnectionHealthMonitor()
        // Cross high RTT threshold -> Slow
        assertEquals(LinkState.Slow, m.evaluate(lastUpdateMs = 10_000, nowMs = 11_000, rttMs = 4_800, failures = 0))
        // RTT improves slightly to 3.0s (below enter 4.5s, above exit 2.5s) -> stays Slow (hysteresis)
        assertEquals(LinkState.Slow, m.evaluate(lastUpdateMs = 11_000, nowMs = 12_000, rttMs = 3_000, failures = 0))
        // RTT drops below exit threshold 2.5s and update is fresh -> recovers to Live
        assertEquals(LinkState.Live, m.evaluate(lastUpdateMs = 12_000, nowMs = 13_000, rttMs = 1_200, failures = 0))

        // Enter Slow via stale gap >= 10s
        assertEquals(LinkState.Slow, m.evaluate(lastUpdateMs = 12_000, nowMs = 22_500, rttMs = 500, failures = 0))
        // Stale still 6s (> exit 5s) even though < 10s -> stays Slow
        assertEquals(LinkState.Slow, m.evaluate(lastUpdateMs = 17_000, nowMs = 23_000, rttMs = 500, failures = 0))
        // Fresh update <= 5s -> Live
        assertEquals(LinkState.Live, m.evaluate(lastUpdateMs = 22_000, nowMs = 24_000, rttMs = 500, failures = 0))
    }

    @Test fun failureCountAndExtendedSilenceEnterAndExitNoSignal() {
        val m = ConnectionHealthMonitor()
        assertEquals(LinkState.Slow, m.evaluate(lastUpdateMs = 10_000, nowMs = 13_000, rttMs = 200, failures = 1))
        assertEquals(LinkState.Slow, m.evaluate(lastUpdateMs = 10_000, nowMs = 16_000, rttMs = 200, failures = 2))
        assertEquals(LinkState.NoSignal, m.evaluate(lastUpdateMs = 10_000, nowMs = 19_000, rttMs = 200, failures = 3))
        // Stays NoSignal until failures clear AND update is fresh
        assertEquals(LinkState.NoSignal, m.evaluate(lastUpdateMs = 10_000, nowMs = 20_000, rttMs = 200, failures = 0))
        assertEquals(LinkState.Live, m.evaluate(lastUpdateMs = 20_000, nowMs = 21_000, rttMs = 300, failures = 0))

        // Silence >= 25s also reaches NoSignal even before 3 poll failures finish
        assertEquals(LinkState.NoSignal, m.evaluate(lastUpdateMs = 20_000, nowMs = 46_000, rttMs = 300, failures = 0))
    }

    @Test fun tunnelProviderExtractsFriendlyName() {
        assertEquals("Cloudflare", tunnelProvider("https://abc-xyz.trycloudflare.com"))
        assertEquals("Pinggy", tunnelProvider("https://foo.a.free.pinggy.link"))
        assertEquals("localhost.run", tunnelProvider("https://123.lhr.life"))
        assertEquals("Local", tunnelProvider("http://127.0.0.1:8080"))
        assertEquals("Unknown", tunnelProvider(null))
    }

    @Test fun formatsDurationShortCleanly() {
        assertEquals("0s", formatDurationShort(-4))
        assertEquals("42s", formatDurationShort(42))
        assertEquals("2m 5s", formatDurationShort(125))
        assertEquals("1h 2m", formatDurationShort(3725))
    }
}
