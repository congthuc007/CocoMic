package com.kaius.cocomic

import java.nio.ByteBuffer
import java.nio.ByteOrder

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
    private var head = 0
    private var size = 0
    @Volatile var gain = 1f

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

    @Synchronized
    fun addTo(output: IntArray) {
        val count = minOf(output.size, size)
        val level = gain
        for (index in 0 until count) {
            output[index] += (ring[head] * level).toInt()
            head = (head + 1) % ring.size
        }
        size -= count
    }

    @Synchronized
    fun clear() { head = 0; size = 0 }
}
