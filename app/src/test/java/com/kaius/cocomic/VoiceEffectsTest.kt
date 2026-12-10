package com.kaius.cocomic

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceEffectsTest {
    @Test fun `dry profile is an exact passthrough`() {
        val dsp = VoiceProcessor()
        for (sample in listOf(-1f, -0.21875f, 0f, 0.21875f, 0.999f)) {
            assertEquals(sample, dsp.process(sample), 0f)
        }
    }

    @Test fun `custom echo returns after 120 ms and reset clears its tail`() {
        val dsp = VoiceProcessor()
        dsp.configure(VoiceEffects(VoicePreset.CUSTOM, echo = 55))
        assertTrue(abs(dsp.process(0.8f)) > 0.01f)
        repeat(5_759) { dsp.process(0f) }
        assertTrue(abs(dsp.process(0f)) > 0.01f)
        dsp.reset()
        repeat(6_000) { assertEquals(0f, dsp.process(0f), 0f) }
    }

    @Test fun `active effects limit strong input and pass silence cleanly`() {
        val dsp = VoiceProcessor()
        dsp.configure(VoiceEffects(VoicePreset.LIVE))
        repeat(6_000) { index ->
            val input = if (index % 80 < 40) 3.6f else -3.6f
            assertTrue(abs(dsp.process(input)) <= 0.89126f)
        }
        dsp.reset()
        assertEquals(0f, dsp.process(0f), 0f)
    }

    @Test fun `feedback protection attenuates a stable strong tone`() {
        val guard = FeedbackFilter(SAMPLE_RATE)
        var original = 0.0
        var filtered = 0.0
        repeat(SAMPLE_RATE) { index ->
            val sample = (0.5 * sin(2 * PI * 1_000 * index / SAMPLE_RATE)).toFloat()
            val result = guard.process(sample, sample)
            if (index >= SAMPLE_RATE / 2) {
                original += sample * sample
                filtered += result * result
            }
        }
        assertTrue("energy ratio = ${filtered / original}", filtered / original < 0.12)
    }
}
