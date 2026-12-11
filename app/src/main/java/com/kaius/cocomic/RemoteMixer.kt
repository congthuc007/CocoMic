package com.kaius.cocomic

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.withSign

internal const val MAX_WEB_MIC_GAIN = 200

internal class RemoteMixer {
    @Volatile private var channels = emptyMap<String, RemotePcm>()
    private val mix = IntArray(SAMPLE_RATE / 100)

    fun add(id: String): RemotePcm = RemotePcm().also { channels = channels + (id to it) }
    fun remove(id: String) { channels = channels - id }

    fun render(into: ShortArray, includeLocal: Boolean = false) {
        mix.fill(0)
        if (includeLocal) for (index in into.indices) mix[index] = into[index].toInt()
        for (channel in channels.values) channel.addTo(mix)
        for (index in into.indices) into[index] = mix[index].coerceIn(-32768, 32767).toShort()
    }
}

internal class RemotePcm {
    private val ring = ShortArray(SAMPLE_RATE * 60 / 1_000)
    private val block = ShortArray(SAMPLE_RATE / 100)
    private val processor = VoiceProcessor()
    private var head = 0
    private var size = 0
    @Volatile var gain = 1f
    @Volatile var active = true
    @Volatile var preset = VoicePreset.DRY
    private var audible = false
    private var lastPreset = VoicePreset.DRY

    @Synchronized
    fun offer(data: ByteBuffer, bits: Int, rate: Int, channels: Int, frames: Int) {
        if (bits != 16 || rate !in 8_000..96_000 || channels !in 1..2 || frames !in 1..(rate / 10)) return
        if (data.remaining() < frames * channels * 2) return
        val buffer = data.duplicate().order(ByteOrder.nativeOrder())
        val start = buffer.position()
        val count = frames * SAMPLE_RATE / rate
        for (index in 0 until count) {
            val frame = index * rate / SAMPLE_RATE
            val offset = start + 2 * frame * channels
            var sample = buffer.getShort(offset).toInt()
            if (channels == 2) sample = (sample + buffer.getShort(offset + 2)) / 2
            if (size == ring.size) {
                head = (head + 1) % ring.size
                size--
            }
            ring[(head + size) % ring.size] = sample.toShort()
            size++
        }
    }

    fun addTo(output: IntArray) {
        drain(output.size)
        val level = gain
        if (!active || level == 0f) {
            if (audible) processor.reset()
            audible = false
            return
        }
        audible = true
        val next = preset
        if (next != lastPreset) {
            processor.configure(VoiceEffects(next))
            lastPreset = next
        }
        for (index in output.indices) {
            val sample = processor.process(block[index] / 32_768f) * level
            val magnitude = abs(sample)
            // Keep normal gain linear. As boosted peaks approach full scale, ease them into the ceiling.
            val limited = if (level > 1f && magnitude > 0.75f) {
                val over = magnitude - 0.75f
                (0.75f + 0.25f * over / (0.25f + over)).withSign(sample)
            } else sample
            output[index] += (limited * 32_768f).toInt()
        }
    }

    @Synchronized
    private fun drain(length: Int) {
        val count = minOf(length, size)
        for (index in 0 until count) {
            block[index] = ring[head]
            head = (head + 1) % ring.size
        }
        block.fill(0, count, length)
        size -= count
    }

    @Synchronized
    fun clear() { head = 0; size = 0 }
}
