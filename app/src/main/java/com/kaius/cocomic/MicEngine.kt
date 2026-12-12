package com.kaius.cocomic

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

internal enum class Output(val label: String) {
    SPEAKER("Loa máy"), BLUETOOTH("Loa Bluetooth");

    fun matches(device: AudioDeviceInfo?): Boolean = when (this) {
        SPEAKER -> device?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER ||
            (Build.VERSION.SDK_INT >= 30 && device?.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE)
        BLUETOOTH -> device?.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            (Build.VERSION.SDK_INT >= 31 && device?.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
    }
}

internal data class Diagnostics(
    val input: String? = null,
    val output: String? = null,
    val routeReady: Boolean = false,
    val hasLocalInput: Boolean = false,
    val inputPeak: Float = 0f,
    val underruns: Int = 0,
    val latency: LatencyStats? = null,
)

internal class MicEngine(
    private val audioManager: AudioManager,
    private val output: Output,
    private val remote: RemoteMixer?,
    private val captureLocal: Boolean,
    private val publish: (Diagnostics) -> Unit,
    private val finished: (String?) -> Unit,
) {
    private val running = AtomicBoolean(true)
    val outputGate = MicOutputGate()
    @Volatile var gainPercent = DEFAULT_GAIN
    @Volatile var voiceEffects = VoiceEffects(feedbackGuard = true)

    fun start() = Thread(::run, "CocoMic audio").start()

    fun stop() { running.set(false) }

    @SuppressLint("MissingPermission") // The activity grants RECORD_AUDIO before starting the service.
    private fun run() {
        var record: AudioRecord? = null
        var track: AudioTrack? = null
        var failure: String? = null
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val outputBuffer = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, PCM)
            check(outputBuffer > 0) { "Thiết bị không hỗ trợ đầu ra 48 kHz." }
            if (captureLocal) {
                val inputBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, PCM)
                check(inputBuffer > 0) { "Thiết bị không hỗ trợ mic 48 kHz." }
                val mic = AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(format(AudioFormat.CHANNEL_IN_MONO))
                    .setBufferSizeInBytes(maxOf(inputBuffer * 2, BLOCK * 4))
                    .build().also { record = it }
                check(mic.state == AudioRecord.STATE_INITIALIZED) { "Không khởi tạo được mic." }
                val builtIn = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
                if (builtIn != null) mic.setPreferredDevice(builtIn)
            }

            val speaker = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build())
                .setAudioFormat(format(AudioFormat.CHANNEL_OUT_MONO))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(outputBuffer, BLOCK * 4))
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build().also { track = it }
            check(speaker.state == AudioTrack.STATE_INITIALIZED) { "Không khởi tạo được đầu ra âm thanh." }

            // Android's media route is shared with YouTube. Start silent until both routes are known.
            speaker.setVolume(0f)
            if (running.get()) {
                record?.let {
                    it.startRecording()
                    check(it.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Không mở được mic." }
                }
                speaker.play()
                pump(record, speaker)
            }
        } catch (error: RuntimeException) {
            if (running.get()) failure = error.message ?: "Đường âm thanh bị gián đoạn."
        } finally {
            track?.let {
                runCatching { it.pause() }
                runCatching { it.flush() }
                runCatching { it.release() }
            }
            record?.let {
                runCatching { it.stop() }
                runCatching { it.release() }
            }
            finished(failure)
        }
    }

    private fun pump(mic: AudioRecord?, speaker: AudioTrack) {
        val buffer = ShortArray(BLOCK)
        val voice = FloatArray(BLOCK)
        val inputClock = AudioTimestamp()
        val outputClock = AudioTimestamp()
        val voiceOutput = VoiceOutput()
        val samples = LatencyWindow()
        var inputId: Int? = null
        var outputId: Int? = null
        var stableSince = 0L
        var nextSample = 0L
        var nextPublish = 0L
        var lastOutputFrame = -1L
        var outputVolume = 0f
        var peak = 0f
        var latency: LatencyStats? = null
        var previouslyAudible = false
        var loggedRemotePlayback = false
        while (running.get()) {
            if (mic != null && !fill(mic, buffer)) return
            val inputDevice = mic?.routedDevice
            val localReady = inputDevice?.type == AudioDeviceInfo.TYPE_BUILTIN_MIC
            if (remote != null) remote.render(voice, buffer.takeIf { localReady })
            else for (index in voice.indices) voice[index] = buffer[index] / 32_768f
            val outputDevice = speaker.routedDevice
            val routeReady = (remote != null || localReady) && output.matches(outputDevice)
            val deviceChanged = inputId != inputDevice?.id || outputId != outputDevice?.id
            val interrupted = outputGate.updateRoute(routeReady, if (remote == null) deviceChanged else outputId != outputDevice?.id)
            val now = SystemClock.elapsedRealtime()
            if (deviceChanged) {
                inputId = inputDevice?.id
                outputId = outputDevice?.id
                stableSince = now
                nextSample = now + 1_000
                lastOutputFrame = -1L
                samples.clear()
                latency = null
            }

            val allowed = outputGate.canOutput()
            val gain = gainPercent / 100f
            val volume = if (allowed && gain > 0f) 1f else 0f
            if (outputVolume != volume) {
                speaker.setVolume(volume)
                outputVolume = volume
            }
            for (sample in voice) peak = maxOf(peak, abs(sample).coerceAtMost(1f))
            if (allowed && volume > 0f) {
                voiceOutput.render(voice, buffer, gain, voiceEffects)
            } else {
                if (previouslyAudible) voiceOutput.reset()
                buffer.fill(0)
            }
            previouslyAudible = allowed && volume > 0f
            if (!write(speaker, buffer)) return
            if (remote != null && mic == null && !loggedRemotePlayback && volume > 0f && peak > 0.003f) {
                loggedRemotePlayback = true
                Log.i("CocoMic", "WebRTC PCM reached AudioTrack on the selected media route")
            }

            if (mic != null && localReady && routeReady && now - stableSince >= 1_000 && now >= nextSample) {
                val previousFrame = lastOutputFrame
                nextSample = now + 1_000
                if (speaker.getTimestamp(outputClock) && outputClock.framePosition > previousFrame) {
                    lastOutputFrame = outputClock.framePosition
                    if (previousFrame >= 0 && mic.getTimestamp(inputClock, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
                        latency = estimateLatencyMs(
                            inputClock.framePosition, inputClock.nanoTime, outputClock.framePosition,
                            outputClock.nanoTime, System.nanoTime(),
                        )?.let(samples::add)
                        if (latency != null) nextSample = now + 10_000
                    }
                } else {
                    latency = null
                }
            }

            if (deviceChanged || interrupted || now >= nextPublish) {
                val diagnostics = Diagnostics(
                    input = if (remote != null) (if (localReady) "Mic máy và WebRTC" else "Mic WebRTC") else inputDevice?.let {
                        if (it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC) "Mic máy" else it.productName.toString()
                    },
                    output = outputDevice?.let { if (Output.SPEAKER.matches(it)) "Loa máy" else it.productName.toString() },
                    routeReady = routeReady,
                    hasLocalInput = localReady,
                    inputPeak = peak,
                    underruns = speaker.underrunCount,
                    latency = latency,
                )
                publish(diagnostics)
                peak = 0f
                nextPublish = now + 250
            }
        }
    }

    private fun fill(record: AudioRecord, buffer: ShortArray): Boolean = transfer(buffer.size, "đọc mic") { offset ->
        record.read(buffer, offset, buffer.size - offset, AudioRecord.READ_NON_BLOCKING)
    }

    private fun write(track: AudioTrack, buffer: ShortArray): Boolean = transfer(buffer.size, "phát mic") { offset ->
        track.write(buffer, offset, buffer.size - offset, AudioTrack.WRITE_NON_BLOCKING)
    }

    private inline fun transfer(size: Int, operation: String, move: (Int) -> Int): Boolean {
        var offset = 0
        var deadline = SystemClock.elapsedRealtime() + 2_000
        while (offset < size && running.get()) {
            val count = move(offset)
            check(count >= 0) { "Lỗi $operation ($count)." }
            if (count == 0) {
                check(SystemClock.elapsedRealtime() < deadline) { "Hết thời gian $operation." }
                SystemClock.sleep(2)
            } else {
                offset += count
                deadline = SystemClock.elapsedRealtime() + 2_000
            }
        }
        return offset == size
    }

    private fun format(channel: Int) = AudioFormat.Builder().setEncoding(PCM)
        .setSampleRate(SAMPLE_RATE).setChannelMask(channel).build()

    private companion object {
        const val PCM = AudioFormat.ENCODING_PCM_16BIT
        const val BLOCK = SAMPLE_RATE / 100
    }
}
