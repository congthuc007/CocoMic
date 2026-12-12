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

    @Test fun `loud summed vocals and backing bleed leave headroom with dry and live presets`() {
        for (preset in listOf(VoicePreset.DRY, VoicePreset.LIVE)) {
            val output = VoiceOutput()
            val voice = FloatArray(480)
            val pcm = ShortArray(480)
            repeat(100) { block ->
                for (index in voice.indices) {
                    val time = (block * voice.size + index) / SAMPLE_RATE.toDouble()
                    voice[index] = (2.7 * sin(2 * PI * 180 * time) + 0.4 * sin(2 * PI * 1240 * time)).toFloat()
                }
                output.render(voice, pcm, 1f, VoiceEffects(preset))
                assertTrue(pcm.any { it.toInt() != 0 })
                assertTrue(pcm.all { abs(it.toInt()) <= 29_205 })
            }
            output.reset()
            voice.fill(0f)
            output.render(voice, pcm, 1f, VoiceEffects(preset))
            assertTrue(pcm.all { it.toInt() == 0 })
        }
    }

    @Test fun `feedback guard suppresses a whistle without taking out the lower accompaniment`() {
        for (frequency in listOf(460, 2100)) {
            val dsp = VoiceProcessor().apply { configure(VoiceEffects(feedbackGuard = true)) }
            var voice = 0.0
            var whistle = 0.0
            repeat(SAMPLE_RATE) { index ->
                val backing = sin(2 * PI * 180 * index / SAMPLE_RATE)
                val tone = sin(2 * PI * frequency * index / SAMPLE_RATE)
                val processed = dsp.process((0.10 * backing + 0.45 * tone).toFloat())
                if (index >= SAMPLE_RATE / 2) {
                    voice += processed * backing
                    whistle += processed * tone
                }
            }
            assertTrue("backing at $frequency Hz", voice * 4 / SAMPLE_RATE > 0.08)
            assertTrue("whistle at $frequency Hz", abs(whistle * 4 / SAMPLE_RATE) < 0.12)
        }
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
