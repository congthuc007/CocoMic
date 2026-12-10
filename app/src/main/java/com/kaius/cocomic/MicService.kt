package com.kaius.cocomic

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class Session { IDLE, STARTING, RUNNING, STOPPING }

internal data class MicState(
    val session: Session = Session.IDLE,
    val output: Output? = null,
    val gain: Int = 15,
    val muted: Boolean = false,
    val diagnostics: Diagnostics = Diagnostics(),
    val message: String? = null,
)

class MicService : Service() {
    private var engine: MicEngine? = null

    private val outputLost = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && engine != null) {
                muteAfterOutputLoss()
            }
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
            STOP -> engine?.let {
                state.value = state.value.copy(session = Session.STOPPING)
                it.stop()
            } ?: stopSelf()
            MUTE -> engine?.let {
                val current = state.value
                if (!current.muted || current.diagnostics.routeReady) {
                    it.setMuted(!current.muted)
                    state.value = current.copy(muted = !current.muted, message = null)
                }
            } ?: stopSelf()
            GAIN -> engine?.let {
                val gain = intent.getIntExtra(GAIN, 15).coerceIn(0, 100)
                it.gainPercent = gain
                state.value = state.value.copy(gain = gain)
            } ?: stopSelf()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun begin(intent: Intent) {
        val output = Output.entries.firstOrNull { it.name == intent.getStringExtra(ROUTE) } ?: Output.SPEAKER
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(NOTIFICATION_ID, notification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIFICATION_ID, notification())
            }
            val gain = intent.getIntExtra(GAIN, 15).coerceIn(0, 100)
            state.value = MicState(session = Session.STARTING, output = output, gain = gain)
            engine = MicEngine(getSystemService(AudioManager::class.java), output, ::onDiagnostics, ::onFinished)
                .also { it.gainPercent = gain }
            engine?.start()
        } catch (error: RuntimeException) {
            onFinished(error.message ?: "Không thể chạy mic trong nền.")
        }
    }

    private fun onDiagnostics(diagnostics: Diagnostics) {
        mainExecutorCompat {
            var current = state.value
            if (engine != null && current.session != Session.STOPPING) {
                if (current.diagnostics.routeReady && !diagnostics.routeReady) {
                    muteAfterOutputLoss()
                    current = state.value
                }
                val previous = current.diagnostics
                if (diagnostics.output != previous.output || diagnostics.input != previous.input ||
                    diagnostics.latency != previous.latency) {
                    Log.i("CocoMic", "input=${diagnostics.input}, output=${diagnostics.output}, " +
                        "matchingRoute=${diagnostics.routeReady}, muted=${current.muted}, " +
                        "underruns=${diagnostics.underruns}, estimate=${diagnostics.latency}")
                }
                state.value = current.copy(session = Session.RUNNING, diagnostics = diagnostics)
            }
        }
    }

    private fun muteAfterOutputLoss() {
        engine?.setMuted(true)
        state.value = state.value.copy(muted = true, message = "Đường âm thanh đã đổi. Chọn lại đầu ra rồi bỏ tắt tiếng.")
    }

    private fun onFinished(message: String?) {
        mainExecutorCompat {
            engine = null
            if (message != null) Log.w("CocoMic", message)
            state.value = MicState(gain = state.value.gain, message = message)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun mainExecutorCompat(action: () -> Unit) { mainHandler.post { action() } }

    private fun notification(): Notification {
        val immutable = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), immutable)
        val stop = PendingIntent.getService(this, 1, command(this, STOP), immutable)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_mic_status)
            .setContentTitle("CocoMic đang dùng mic")
            .setContentText("Nhấn để xem đầu ra và độ trễ.")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Tắt mic", stop).build())
            .build()
    }

    override fun onDestroy() {
        unregisterReceiver(outputLost)
        val active = engine
        engine = null
        active?.stop()
        if (active != null) state.value = MicState(gain = state.value.gain)
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    internal companion object {
        const val START = "com.kaius.cocomic.START"
        const val STOP = "com.kaius.cocomic.STOP"
        const val MUTE = "com.kaius.cocomic.MUTE"
        const val GAIN = "com.kaius.cocomic.GAIN"
        const val ROUTE = "route"
        private const val CHANNEL = "mic"
        private const val NOTIFICATION_ID = 1
        private val state = MutableStateFlow(MicState())
        val current = state.asStateFlow()

        fun command(context: Context, action: String) = Intent(context, MicService::class.java).setAction(action)
    }
}
