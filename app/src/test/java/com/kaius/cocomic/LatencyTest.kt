package com.kaius.cocomic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LatencyTest {
    @Test fun `aligns different input and output frame positions before subtracting`() {
        assertEquals(100.0, estimateLatencyMs(48_000, 1_000_000_000,
            43_200, 1_000_000_000, 1_020_000_000)!!, 0.0001)
        assertEquals(100.0, estimateLatencyMs(48_000, 1_000_000_000,
            45_600, 1_050_000_000, 1_060_000_000)!!, 0.0001)
    }

    @Test fun `rejects stale or unmapped samples`() {
        assertNull(estimateLatencyMs(48_000, 1_000_000_000, 43_200, 1_000_000_000, 3_000_000_000))
        assertNull(estimateLatencyMs(0, 1_000_000_000, 43_200, 1_000_000_000, 1_020_000_000))
        assertNull(estimateLatencyMs(43_200, 1_000_000_000, 48_000, 1_000_000_000, 1_020_000_000))
    }

    @Test fun `retains only the last 25 samples and resets for a new route`() {
        val window = LatencyWindow()
        assertEquals(30.0, window.add(30.0).medianMs, 0.0001)
        assertEquals(40.0, window.add(50.0).medianMs, 0.0001)
        window.clear()
        repeat(25) { window.add(it.toDouble()) }
        assertEquals(LatencyStats(25.0, 13.0, 25), window.add(25.0))
        window.clear()
        assertEquals(LatencyStats(80.0, 80.0, 1), window.add(80.0))
    }
}
