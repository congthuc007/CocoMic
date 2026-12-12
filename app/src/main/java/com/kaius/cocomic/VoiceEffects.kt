package com.kaius.cocomic

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

internal enum class VoicePreset(val label: String, val echo: Int, val reverb: Int, val bass: Int, val mid: Int, val treble: Int) {
    DRY("Gốc", 0, 0, 0, 0, 0),
    NATURAL("Tự nhiên", 0, 6, 0, 0, 1),
    KARAOKE("Karaoke", 24, 15, 1, 0, 2),
    STUDIO("Studio", 0, 10, 0, 1, 2),
    BOLERO("Bolero", 32, 23, 2, 1, 0),
    LIVE("Sân khấu", 16, 28, 1, 0, 3),
    CUSTOM("Tùy chỉnh", 0, 0, 0, 0, 0),
}

internal data class VoiceEffects(
    val preset: VoicePreset = VoicePreset.DRY,
    val echo: Int = preset.echo,
    val reverb: Int = preset.reverb,
    val bass: Int = preset.bass,
    val mid: Int = preset.mid,
    val treble: Int = preset.treble,
    val feedbackGuard: Boolean = false,
)

internal class VoiceProcessor(private val sampleRate: Int = SAMPLE_RATE) {
    private var settings = VoiceEffects()
    private val echo = Delay(sampleRate * 120 / 1_000)
    private val room1 = Delay(sampleRate * 29 / 1_000)
    private val room2 = Delay(sampleRate * 43 / 1_000)
    private val rumble = coefficient(80)
    private val lowBand = coefficient(250)
    private val highBand = coefficient(3_000)
    private val protection = FeedbackFilter(sampleRate)
    private var previous = 0f
    private var highPass = 0f
    private var low = 0f
    private var upper = 0f
    private var envelope = 0f
    private var gate = 0f
    private var bassGain = 1f
    private var midGain = 1f
    private var trebleGain = 1f
    private var dry = true

    fun configure(next: VoiceEffects) {
        if (settings == next) return
        if (settings.preset == VoicePreset.DRY || next.preset == VoicePreset.DRY) reset()
        if (settings.feedbackGuard != next.feedbackGuard) protection.reset()
        settings = next
        dry = next.preset == VoicePreset.DRY
        bassGain = db(next.bass)
        midGain = db(next.mid)
        trebleGain = db(next.treble)
    }

    fun process(normalized: Float): Float {
        if (dry) return if (settings.feedbackGuard) protection.process(normalized, normalized) else normalized
        var signal = normalized
        if (!dry) {
            highPass = rumble * (highPass + signal - previous)
            previous = signal
            low = lowBand * low + (1f - lowBand) * highPass
            upper = highBand * upper + (1f - highBand) * highPass
            signal = low * bassGain + (upper - low) * midGain + (highPass - upper) * trebleGain

            val peak = abs(signal)
            envelope += (peak - envelope) * if (peak > envelope) 0.08f else 0.001f
            val target = if (envelope > 0.0018f) 1f else 0f
            gate += (target - gate) * if (target > gate) 0.08f else 0.0008f
            if (envelope > 0.126f) signal *= (0.126f + (envelope - 0.126f) / 3f) / envelope
            signal *= gate
            if (settings.feedbackGuard) signal = protection.process(normalized, signal)

            val delayed = echo.feed(signal, 0.20f)
            val reflections = (room1.feed(signal, 0.34f) + room2.feed(signal, 0.27f)) * 0.5f
            signal += delayed * (settings.echo / 100f) + reflections * (settings.reverb / 100f)
        }
        return signal
    }

    fun reset() {
        previous = 0f
        highPass = 0f
        low = 0f
        upper = 0f
        envelope = 0f
        gate = 0f
        echo.clear()
        room1.clear()
        room2.clear()
        protection.reset()
    }

    private fun coefficient(hz: Int) = exp(-2.0 * PI * hz / sampleRate).toFloat()
    private fun db(value: Int) = 10.0.pow(value.coerceIn(-6, 6) / 20.0).toFloat()

    private class Delay(length: Int) {
        private val history = FloatArray(length)
        private var position = 0

        fun feed(input: Float, feedback: Float): Float {
            val sample = history[position]
            history[position] = input + sample * feedback
            position = (position + 1) % history.size
            return sample
        }

        fun clear() { history.fill(0f); position = 0 }
    }

}

// Require a sustained, near-sinusoidal tone before engaging a temporary narrow notch.
internal class FeedbackFilter(private val rate: Int) {
    private val detectionRate = rate / 4
    private val block = FloatArray(detectionRate / 25)
    private val scores = FloatArray(detectionRate / 350 + 2)
    private val fadeStep = 1f / (rate * 8 / 1_000)
    private var index = 0
    private var downsample = 0
    private var estimate = 0f
    private var streak = 0
    private var frequency = 0f
    private var hold = 0
    private var b0 = 1f
    private var b1 = 0f
    private var a2 = 0f
    private var z1 = 0f
    private var z2 = 0f
    private var smoothed = 0f
    private var wet = 0f

    fun process(detector: Float, audio: Float): Float {
        smoothed += (detector - smoothed) * 0.45f
        if (++downsample == 4) {
            downsample = 0
            block[index++] = smoothed
            if (index == block.size) { index = 0; detect() }
        }
        wet = if (hold > 0) {
            hold--
            (wet + fadeStep).coerceAtMost(1f)
        } else (wet - fadeStep).coerceAtLeast(0f)
        if (wet == 0f) return audio
        val result = b0 * audio + z1
        z1 = b1 * (audio - result) + z2
        z2 = b0 * audio - a2 * result
        return audio + wet * (result - audio)
    }

    private fun detect() {
        var energy = 0f
        for (sample in block) energy += sample * sample
        val hz = if (energy > block.size * 0.001225f) findTone(energy) else 0f
        if (hz <= 0f || abs(estimate - hz) > hz * 0.04f) {
            streak = 0
            estimate = hz
            return
        }
        if (++streak < 3) return
        if (hold == 0 || abs(frequency - hz) > hz * 0.025f) tune(hz)
        hold = rate * 2
    }

    private fun findTone(energy: Float): Float {
        for (lag in 2 until scores.size) {
            var sum = 0f
            for (i in lag until block.size) sum += block[i] * block[i - lag]
            scores[lag] = sum / energy
        }
        for (lag in 3 until scores.lastIndex) {
            val center = scores[lag]
            val left = scores[lag - 1]
            val right = scores[lag + 1]
            if (center < 0.80f || center < left || center <= right) continue
            val shift = (0.5f * (left - right) / (left - 2f * center + right)).coerceIn(-0.5f, 0.5f)
            val hz = detectionRate / (lag + shift)
            val factor = (2 * cos(2 * PI * hz / detectionRate)).toFloat()
            var first = 0f
            var second = 0f
            for (sample in block) {
                val next = sample + factor * first - second
                second = first
                first = next
            }
            val concentration = 2 * (first * first + second * second - factor * first * second) / (energy * block.size)
            if (concentration >= 0.65f) return hz
        }
        return 0f
    }

    private fun tune(hz: Float) {
        frequency = hz
        val radians = 2 * PI * hz / rate
        val alpha = sin(radians) / 16
        b0 = (1 / (1 + alpha)).toFloat()
        b1 = (-2 * cos(radians) / (1 + alpha)).toFloat()
        a2 = ((1 - alpha) / (1 + alpha)).toFloat()
        z1 = 0f
        z2 = 0f
    }

    fun reset() {
        index = 0
        downsample = 0
        smoothed = 0f
        estimate = 0f
        streak = 0
        hold = 0
        wet = 0f
        z1 = 0f
        z2 = 0f
    }
}
