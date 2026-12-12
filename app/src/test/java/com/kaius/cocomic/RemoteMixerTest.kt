package com.kaius.cocomic

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteMixerTest {
    @Test fun `mixes stereo down to mono and converts 24 kHz frames`() {
        val mixer = RemoteMixer()
        val source = mixer.add("one")
        source.offer(buffer(100, 300, 200, 400), 16, 24_000, 2, 2)
        val block = FloatArray(4)
        mixer.render(block)
        assertPcm(shortArrayOf(200, 200, 300, 300), block)
        mixer.render(block)
        assertPcm(ShortArray(4), block)
    }

    @Test fun `caps queued samples and keeps newest audio`() {
        val mixer = RemoteMixer()
        val source = mixer.add("one")
        source.offer(buffer(*ShortArray(2_880) { 10 }), 16, 48_000, 1, 2_880)
        source.offer(buffer(*ShortArray(2_880) { 500 }), 16, 48_000, 1, 2_880)
        val block = FloatArray(480)
        repeat(6) { mixer.render(block); assertEquals(500f / 32_768, block.first(), 0f) }
        mixer.render(block)
        assertPcm(ShortArray(480), block)
    }

    @Test fun `preserves loud sums until the output limiter`() {
        val mixer = RemoteMixer()
        mixer.add("one").offer(buffer(30_000, -30_000), 16, 48_000, 1, 2)
        mixer.add("two").offer(buffer(30_000, -30_000), 16, 48_000, 1, 2)
        val block = FloatArray(2)
        mixer.render(block)
        assertArrayEquals(floatArrayOf(60_000f / 32_768, -60_000f / 32_768), block, 0f)
        mixer.remove("one")
        mixer.render(block)
        assertPcm(ShortArray(2), block)
    }

    @Test fun `keeps local audio and applies each remote gain independently`() {
        val mixer = RemoteMixer()
        val one = mixer.add("one").apply { gain = 0.5f }
        val two = mixer.add("two").apply { gain = 0f }
        one.offer(buffer(200, -200), 16, 48_000, 1, 2)
        two.offer(buffer(700, 700), 16, 48_000, 1, 2)
        val block = FloatArray(2)
        mixer.render(block, local = shortArrayOf(400, 400))
        assertPcm(shortArrayOf(500, 300), block)
    }

    @Test fun `boosts quiet and loud web input linearly before the output limiter`() {
        val mixer = RemoteMixer()
        val source = mixer.add("one").apply { gain = 2f }
        source.offer(buffer(4_000, -4_000, 30_000, -30_000), 16, 48_000, 1, 4)
        val block = FloatArray(4)
        mixer.render(block)
        assertArrayEquals(floatArrayOf(8_000f, -8_000f, 60_000f, -60_000f).map { it / 32_768 }.toFloatArray(), block, 0f)
    }

    private fun assertPcm(expected: ShortArray, actual: FloatArray) =
        assertArrayEquals(expected, ShortArray(actual.size) { (actual[it] * 32_768).toInt().toShort() })

    @Test fun `requires a clean HTTPS origin for signaling`() {
        assertNotNull(signalingOrigin(" https://example.com:8443/ "))
        assertNull(signalingOrigin("http://example.com"))
        assertNull(signalingOrigin("https://secret@example.com"))
        assertNull(signalingOrigin("https://example.com/not-an-origin"))
        assertNull(signalingOrigin("http://127.0.0.1:8080"))
        assertNotNull(signalingOrigin("http://127.0.0.1:8080", allowLoopback = true))
        assertNull(signalingOrigin("http://192.168.1.10:8080", allowLoopback = true))
    }

    private fun buffer(vararg values: Short): ByteBuffer = ByteBuffer.allocate(values.size * 2)
        .order(ByteOrder.nativeOrder()).apply { values.forEach { putShort(it) }; flip() }
}
