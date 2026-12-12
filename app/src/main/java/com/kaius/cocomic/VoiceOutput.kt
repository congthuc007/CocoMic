package com.kaius.cocomic

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/** Process the already-available audio block before converting it to PCM16. */
internal class VoiceOutput {
    private val processor = VoiceProcessor()
    private val release = (1.0 - exp(-1.0 / (0.15 * SAMPLE_RATE))).toFloat()
    private val volumeStep = 1f / (SAMPLE_RATE / 100)
    private var limiterGain = 1f
    private var volume = 0f

    fun render(voice: FloatArray, pcm: ShortArray, target: Float, effects: VoiceEffects) {
        processor.configure(effects)
        var peak = 0f
        for (index in voice.indices) {
            volume += (target - volume).coerceIn(-volumeStep, volumeStep)
            val sample = processor.process(voice[index]) * volume
            voice[index] = sample
            peak = maxOf(peak, abs(sample))
        }
        val safeGain = if (peak > CEILING) CEILING / peak else 1f
        limiterGain = minOf(limiterGain, safeGain)
        for (index in voice.indices) {
            pcm[index] = (voice[index] * limiterGain * 32_768f).roundToInt().toShort()
            limiterGain = minOf(safeGain, limiterGain + (1f - limiterGain) * release)
        }
    }

    fun reset() {
        processor.reset()
        volume = 0f
        limiterGain = 1f
    }

    companion object { const val CEILING = 0.89125f }
}
