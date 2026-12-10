package com.kaius.cocomic

internal const val SAMPLE_RATE = 48_000

internal data class LatencyStats(val latestMs: Double, val medianMs: Double, val count: Int)

internal class LatencyWindow {
    private val samples = ArrayDeque<Double>()

    fun clear() = samples.clear()

    fun add(milliseconds: Double): LatencyStats {
        if (samples.size == 25) samples.removeFirst()
        samples.addLast(milliseconds)
        val sorted = samples.sorted()
        val middle = sorted.size / 2
        val median = (sorted[middle] + sorted[(sorted.size - 1) / 2]) / 2
        return LatencyStats(milliseconds, median, sorted.size)
    }
}

// With one playback frame per captured frame and neither stream restarted, the same index
// identifies the same sample on both clocks. Convert their anchors to a common frame index.
internal fun estimateLatencyMs(
    inputFrame: Long,
    inputNanos: Long,
    outputFrame: Long,
    outputNanos: Long,
    nowNanos: Long,
): Double? {
    if (inputFrame <= 0 || outputFrame <= 0) return null
    if (nowNanos - inputNanos !in 0..1_000_000_000L) return null
    if (nowNanos - outputNanos !in -1_000_000_000L..1_000_000_000L) return null
    val elapsedMs = (outputNanos - inputNanos) / 1_000_000.0
    val frameOffsetMs = (inputFrame - outputFrame) * 1_000.0 / SAMPLE_RATE
    return (elapsedMs + frameOffsetMs).takeIf { it in 0.0..2_000.0 }
}
