package com.kaius.cocomic

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal enum class Session { IDLE, STARTING, RUNNING, STOPPING }

internal const val DEFAULT_GAIN = 15
internal const val DEFAULT_WEB_GAIN = 60

internal data class LanTrust(val name: String, val certificate: ByteArray, val appleProfile: ByteArray, val fingerprint: String)

private class LanAddressUnavailable : IllegalStateException()

internal data class MicState(
    val session: Session = Session.IDLE,
    val output: Output? = null,
    val gain: Int = DEFAULT_GAIN,
    val webOnly: Boolean = false,
    val muteReason: MuteReason = MuteReason.NONE,
    val diagnostics: Diagnostics = Diagnostics(),
    val message: String? = null,
    val room: WirelessRoom? = null,
    val lanTrust: LanTrust? = null,
    val iphoneSetupUrl: String? = null,
    val overlay: Boolean = false,
    val effects: VoiceEffects = VoiceEffects(feedbackGuard = true),
) {
    val muted: Boolean get() = muteReason != MuteReason.NONE
    val waitingForWebMic: Boolean get() = room != null && !diagnostics.hasLocalInput &&
        room.mics.none { it.active && !it.muted && it.gain > 0 && it.connection == MicConnection.CONNECTED }
}

class MicService : Service() {
    private var engine: MicEngine? = null
    private var room: RtcRoom? = null
    private var lanServer: LanRoomServer? = null
    private var overlay: MixerOverlay? = null

    private val outputLost = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != AudioManager.ACTION_AUDIO_BECOMING_NOISY) return
            val active = engine ?: return
            val current = state.value
            if (current.session == Session.STOPPING) return
            active.outputGate.disconnect()
            updateState(current.copy(muteReason = active.outputGate.muteReason,
                diagnostics = current.diagnostics.copy(routeReady = false, latency = null)))
        }
    }

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Phiên karaoke", NotificationManager.IMPORTANCE_LOW))
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(outputLost, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(outputLost, filter)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> if (engine == null) begin(intent)
            STOP -> stopSession()
            MUTE, UNMUTE -> if (engine != null) muteSession(intent.action == MUTE) else stopSelf()
            GAIN -> if (engine != null) setGain(intent.getIntExtra(GAIN, DEFAULT_GAIN)) else stopSelf()
            EFFECTS -> if (engine == null) stopSelf() else setEffects(intent)
            OVERLAY -> if (engine == null) stopSelf() else toggleOverlay()
            REFRESH_NOTIFICATION -> if (engine != null) showNotification(state.value) else stopSelf()
            OPEN_IPHONE_SETUP -> if (engine != null) openIphoneSetup() else stopSelf()
            CLOSE_IPHONE_SETUP -> if (engine != null) revokeIphoneSetup() else stopSelf()
            ADD_QR_MIC -> if (engine != null) room?.addQrMic() else stopSelf()
            ACCEPT_QR -> if (engine != null) {
                intent.getStringExtra(QR_ANSWER)?.let { room?.acceptQr(it) }
            } else stopSelf()
            ADMIT, KICK, PEER_MUTE, PEER_GAIN, PEER_PRESET -> {
                val peer = intent.getStringExtra(PEER)
                val active = room
                if (active != null && peer != null) {
                    when (intent.action) {
                        ADMIT -> active.admit(peer)
                        KICK -> active.kick(peer)
                        PEER_MUTE -> active.mute(peer, intent.getBooleanExtra(PEER_MUTE, true))
                        PEER_GAIN -> active.gain(peer, intent.getIntExtra(PEER_GAIN, 100))
                        PEER_PRESET -> active.preset(peer, parsePreset(intent.getStringExtra(PEER_PRESET)))
                    }
                } else if (engine == null) stopSelf()
            }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun begin(intent: Intent) {
        val output = Output.entries.firstOrNull { it.name == intent.getStringExtra(ROUTE) } ?: Output.SPEAKER
        val gain = intent.getIntExtra(GAIN, DEFAULT_GAIN).coerceIn(0, 100)
        val origin = intent.getStringExtra(ORIGIN)?.let(::appSignalingOrigin)
        val hostLan = intent.getBooleanExtra(HOST_LAN, false)
        val qrMode = intent.getBooleanExtra(QR_MODE, false)
        val remote = if (origin != null || hostLan || qrMode) RemoteMixer() else null
        val captureLocal = remote == null || intent.getBooleanExtra(LOCAL_IN_ROOM, false)
        val starting = MicState(session = Session.STARTING, output = output, gain = gain,
            webOnly = !captureLocal,
            room = if (remote != null) WirelessRoom(qrMode = qrMode, qrCreating = qrMode) else null)
        state.value = starting
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
                    (if (captureLocal) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
                startForeground(NOTIFICATION_ID, notification(starting), type)
            } else {
                startForeground(NOTIFICATION_ID, notification(starting))
            }
            engine = MicEngine(getSystemService(AudioManager::class.java), output, remote, captureLocal, ::onDiagnostics, ::onFinished)
                .also { it.gainPercent = gain }
            engine?.start()
            if (remote != null) {
                if (hostLan) startLan(remote, requireNotNull(engine))
                else connectRoom(origin, remote)
            }
        } catch (error: RuntimeException) {
            onFinished(error.message ?: "Không thể chạy mic trong nền.")
        }
    }

    private fun startLan(remote: RemoteMixer, owner: MicEngine) {
        val context = applicationContext
        Thread({
            val result = runCatching {
                val address = lanAddress(context) ?: throw LanAddressUnavailable()
                LanRoomServer.start(context, address)
            }
            // This callback owns the new listener even if the service was destroyed during TLS setup.
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (engine !== owner || state.value.session == Session.STOPPING) {
                    result.getOrNull()?.close()
                    return@post
                }
                result.onSuccess { server ->
                    lanServer = server
                    val certificates = server.certificates
                    updateState(state.value.copy(lanTrust =
                        LanTrust(certificates.caName, certificates.ca.encoded,
                            certificates.appleProfile(), certificates.caFingerprint)))
                    connectRoom(server.origin, remote, server)
                }.onFailure { error ->
                    Log.w("CocoMic", "Cannot start LAN room", error)
                    updateState(state.value.copy(room = WirelessRoom(message =
                        if (error is LanAddressUnavailable) "Kết nối Wi-Fi hoặc bật điểm phát Wi-Fi rồi tạo lại phòng."
                        else "Không mở được phòng HTTPS trên máy này. Đóng phòng rồi thử lại.")))
                }
            }
        }, "CocoMic LAN HTTPS setup").start()
    }

    private fun connectRoom(origin: HttpUrl?, remote: RemoteMixer, local: LanRoomServer? = null) {
        room = RtcRoom(applicationContext, origin, remote, local) { updated ->
            mainExecutorCompat {
                val current = state.value
                if (room != null && current.session != Session.STOPPING) {
                    if (updated.joinUrl == null && current.iphoneSetupUrl != null) revokeIphoneSetup()
                    updateState(state.value.copy(room = updated))
                }
            }
        }.also { it.start() }
    }

    private fun openIphoneSetup() {
        val current = state.value
        if (current.session == Session.STOPPING) return
        val link = current.room?.joinUrl?.toHttpUrlOrNull() ?: return
        val url = lanServer?.openIphoneSetup(link)
        if (url == null) {
            updateState(current.copy(message = "Không mở được QR cài iPhone. Dùng Chia sẻ tệp hồ sơ để cài."))
            return
        }
        updateState(current.copy(iphoneSetupUrl = url, message = null))
        mainHandler.postDelayed({
            if (state.value.iphoneSetupUrl == url) revokeIphoneSetup()
        }, IPHONE_SETUP_MILLIS)
    }

    private fun revokeIphoneSetup() {
        lanServer?.revokeIphoneSetup()
        if (state.value.iphoneSetupUrl != null) updateState(state.value.copy(iphoneSetupUrl = null))
    }

    private fun closeRoom() {
        room?.close()
        room = null
        lanServer?.close()
        lanServer = null
    }

    private fun onDiagnostics(diagnostics: Diagnostics) {
        mainExecutorCompat {
            val current = state.value
            val active = engine
            if (active != null && current.session != Session.STOPPING) {
                val updated = current.copy(session = Session.RUNNING, muteReason = active.outputGate.muteReason,
                    diagnostics = diagnostics)
                val previous = current.diagnostics
                if (diagnostics.output != previous.output || diagnostics.input != previous.input ||
                    diagnostics.latency != previous.latency) {
                    Log.i("CocoMic", "input=${diagnostics.input}, output=${diagnostics.output}, " +
                        "matchingRoute=${diagnostics.routeReady}, muted=${updated.muted}, " +
                        "underruns=${diagnostics.underruns}, estimate=${diagnostics.latency}")
                }
                updateState(updated)
            }
        }
    }

    private fun updateState(updated: MicState) {
        val previous = state.value
        state.value = updated
        overlay?.render(updated)
        if (previous.session == updated.session && previous.muteReason == updated.muteReason &&
            (previous.gain == 0) == (updated.gain == 0) && previous.diagnostics.routeReady == updated.diagnostics.routeReady &&
            previous.diagnostics.output == updated.diagnostics.output && previous.waitingForWebMic == updated.waitingForWebMic) return
        showNotification(updated)
    }

    private fun stopSession() {
        val active = engine
        if (active == null) { stopSelf(); return }
        closeOverlay()
        revokeIphoneSetup()
        updateState(state.value.copy(session = Session.STOPPING, overlay = false))
        room?.close()
        active.stop()
    }

    private fun muteSession(muted: Boolean) {
        val active = engine ?: return
        val current = state.value
        if (current.session != Session.RUNNING) return
        active.outputGate.setMuted(muted)
        updateState(current.copy(muteReason = active.outputGate.muteReason))
    }

    private fun setGain(requested: Int) {
        val active = engine ?: return
        val gain = requested.coerceIn(0, 100)
        active.gainPercent = gain
        updateState(state.value.copy(gain = gain))
    }

    private fun setEffects(intent: Intent) {
        val active = engine ?: return
        val next = VoiceEffects(
            preset = parsePreset(intent.getStringExtra("preset")),
            echo = intent.getIntExtra("echo", 0).coerceIn(0, 70),
            reverb = intent.getIntExtra("reverb", 0).coerceIn(0, 70),
            bass = intent.getIntExtra("bass", 0).coerceIn(-6, 6),
            mid = intent.getIntExtra("mid", 0).coerceIn(-6, 6),
            treble = intent.getIntExtra("treble", 0).coerceIn(-6, 6),
            feedbackGuard = intent.getBooleanExtra("feedback", false),
        )
        active.voiceEffects = next
        updateState(state.value.copy(effects = next))
    }

    private fun toggleOverlay() {
        val current = state.value
        if (current.session != Session.RUNNING) return
        if (overlay != null) {
            hideOverlay()
            return
        }
        val mixer = MixerOverlay(this, ::muteSession, ::setGain, ::stopSession,
            { startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }, ::hideOverlay)
        if (mixer.show()) {
            overlay = mixer
            updateState(current.copy(overlay = true))
        } else updateState(current.copy(message = "Android chưa cho hiển thị nút nổi."))
    }

    private fun hideOverlay() {
        closeOverlay()
        updateState(state.value.copy(overlay = false))
    }

    private fun closeOverlay() {
        val active = overlay
        overlay = null
        active?.dismiss()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        overlay?.reposition()
    }

    @SuppressLint("MissingPermission") // The runtime permission is checked before updating the notification.
    private fun showNotification(updated: MicState) {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(updated))
    }

    private fun onFinished(message: String?) {
        mainExecutorCompat {
            engine = null
            closeOverlay()
            closeRoom()
            if (message != null) Log.w("CocoMic", message)
            val previous = state.value
            state.value = MicState(gain = if (previous.webOnly) DEFAULT_GAIN else previous.gain, message = message)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun mainExecutorCompat(action: () -> Unit) { mainHandler.post { action() } }

    private fun notification(state: MicState): Notification {
        val immutable = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), immutable)
        val stop = PendingIntent.getService(this, 1, command(this, STOP), immutable)
        val content = when {
            state.session == Session.STARTING -> "Đang mở mic…"
            state.session == Session.STOPPING -> "Đang tắt mic…"
            state.muteReason == MuteReason.ROUTE_CHANGED && !state.diagnostics.routeReady -> "Chọn lại đầu ra trên Android."
            state.muteReason == MuteReason.ROUTE_CHANGED -> "Đầu ra đã sẵn sàng. Bỏ tắt tiếng để hát."
            !state.diagnostics.routeReady -> "Đang chờ ${state.output?.label ?: "đầu ra media"}."
            state.muted || state.gain == 0 -> "Mic đang tắt tiếng."
            state.waitingForWebMic -> "Đang chờ mic web phát."
            else -> "Đang phát qua ${state.diagnostics.output ?: "đầu ra media"}."
        }
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic_status)
            .setContentTitle(if (state.room == null) "CocoMic đang dùng mic" else "Phòng mic CocoMic")
            .setContentText(content)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (state.session == Session.RUNNING && (!state.muted || state.diagnostics.routeReady)) {
            val mute = PendingIntent.getService(this, if (state.muted) 3 else 2,
                command(this, if (state.muted) UNMUTE else MUTE), immutable)
            builder.addAction(Notification.Action.Builder(null,
                if (state.muted) "Bỏ tắt tiếng" else "Tắt tiếng", mute).build())
        }
        return builder.addAction(Notification.Action.Builder(null,
            if (state.room == null) "Tắt mic" else "Đóng phòng", stop).build()).build()
    }

    override fun onDestroy() {
        unregisterReceiver(outputLost)
        val active = engine
        engine = null
        closeOverlay()
        closeRoom()
        active?.stop()
        if (active != null) {
            val previous = state.value
            state.value = MicState(gain = if (previous.webOnly) DEFAULT_GAIN else previous.gain)
        }
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    internal companion object {
        const val START = "com.kaius.cocomic.START"
        const val STOP = "com.kaius.cocomic.STOP"
        const val MUTE = "com.kaius.cocomic.MUTE"
        const val UNMUTE = "com.kaius.cocomic.UNMUTE"
        const val REFRESH_NOTIFICATION = "com.kaius.cocomic.REFRESH_NOTIFICATION"
        const val OPEN_IPHONE_SETUP = "com.kaius.cocomic.OPEN_IPHONE_SETUP"
        const val CLOSE_IPHONE_SETUP = "com.kaius.cocomic.CLOSE_IPHONE_SETUP"
        const val ADD_QR_MIC = "com.kaius.cocomic.ADD_QR_MIC"
        const val ACCEPT_QR = "com.kaius.cocomic.ACCEPT_QR"
        const val QR_ANSWER = "qr_answer"
        const val ADMIT = "com.kaius.cocomic.ADMIT"
        const val KICK = "com.kaius.cocomic.KICK"
        const val PEER = "peer"
        const val PEER_MUTE = "com.kaius.cocomic.PEER_MUTE"
        const val PEER_GAIN = "com.kaius.cocomic.PEER_GAIN"
        const val PEER_PRESET = "com.kaius.cocomic.PEER_PRESET"
        private const val EFFECTS = "com.kaius.cocomic.EFFECTS"
        const val ORIGIN = "origin"
        private const val LOCAL_IN_ROOM = "local_in_room"
        private const val HOST_LAN = "host_lan"
        private const val QR_MODE = "qr_mode"
        const val GAIN = "com.kaius.cocomic.GAIN"
        const val OVERLAY = "com.kaius.cocomic.OVERLAY"
        const val ROUTE = "route"
        private const val CHANNEL = "mic"
        private const val NOTIFICATION_ID = 1
        private val state = MutableStateFlow(MicState())
        val current = state.asStateFlow()

        fun command(context: Context, action: String) = Intent(context, MicService::class.java).setAction(action)

        fun effects(context: Context, effects: VoiceEffects): Intent = command(context, EFFECTS)
            .putExtra("preset", effects.preset.name).putExtra("echo", effects.echo).putExtra("reverb", effects.reverb)
            .putExtra("bass", effects.bass).putExtra("mid", effects.mid).putExtra("treble", effects.treble)
            .putExtra("feedback", effects.feedbackGuard)

        private fun parsePreset(name: String?) = VoicePreset.entries.firstOrNull { it.name == name } ?: VoicePreset.DRY

        // Reserve the session synchronously so a second tap cannot enqueue another start.
        fun start(context: Context, output: Output, gain: Int, origin: HttpUrl?, localInRoom: Boolean,
            hostLan: Boolean, qrMode: Boolean) {
            if (state.value.session != Session.IDLE) return
            val previous = state.value
            val wireless = origin != null || hostLan || qrMode
            state.value = MicState(session = Session.STARTING, output = output, gain = gain,
                webOnly = wireless && !localInRoom,
                room = if (wireless) WirelessRoom(qrMode = qrMode, qrCreating = qrMode) else null)
            try {
                context.startForegroundService(command(context, START).putExtra(ROUTE, output.name).putExtra(GAIN, gain)
                    .putExtra(ORIGIN, origin?.toString()).putExtra(LOCAL_IN_ROOM, localInRoom)
                    .putExtra(HOST_LAN, hostLan).putExtra(QR_MODE, qrMode))
            } catch (error: RuntimeException) {
                state.value = previous
                throw error
            }
        }
    }
}
