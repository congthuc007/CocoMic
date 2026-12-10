package com.kaius.cocomic

import android.content.Context
import android.media.AudioAttributes
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.webrtc.AudioTrack
import org.webrtc.AudioTrackSink
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal fun signalingOrigin(raw: String): HttpUrl? = raw.trim().toHttpUrlOrNull()?.takeIf {
    it.isHttps && it.encodedPath == "/" && it.query == null && it.fragment == null &&
        it.username.isEmpty() && it.password.isEmpty()
}

internal enum class MicConnection { PENDING, WAITING, CONNECTING, CONNECTED, LOST }

internal data class WirelessMic(
    val id: String,
    val name: String,
    val connection: MicConnection = MicConnection.PENDING,
    val active: Boolean = false,
)

internal data class WirelessRoom(
    val joinUrl: String? = null,
    val mics: List<WirelessMic> = emptyList(),
    val message: String? = null,
)

internal class RtcRoom(
    private val context: Context,
    private val origin: HttpUrl,
    private val mixer: RemoteMixer,
    private val publish: (WirelessRoom) -> Unit,
) {
    private val worker = Executors.newSingleThreadScheduledExecutor { Thread(it, "CocoMic WebRTC") }
    private val closed = AtomicBoolean()
    private val members = linkedMapOf<String, Member>()
    private var socket: WebSocket? = null
    private var factory: PeerConnectionFactory? = null
    private var joinUrl: String? = null

    fun start() = submit {
        try {
            ensureRtcInitialized(context)
            val module = JavaAudioDeviceModule.builder(context)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .createAudioDeviceModule()
            try {
                module.setSpeakerMute(true)
                factory = PeerConnectionFactory.builder().setAudioDeviceModule(module).createPeerConnectionFactory()
            } finally {
                module.release()
            }
            val request = Request.Builder().url(origin.newBuilder().encodedPath("/ws").build()).build()
            socket = HTTP.newWebSocket(request, listener)
        } catch (_: RuntimeException) {
            failRoom("Không khởi tạo được WebRTC trên thiết bị này.")
        } catch (_: LinkageError) {
            failRoom("Thiết bị này không tải được thư viện WebRTC.")
        }
    }

    fun admit(id: String) = submit {
        val member = members[id] ?: return@submit
        if (member.info.connection != MicConnection.PENDING) return@submit
        if (send("mic.admit", id)) {
            member.info = member.info.copy(connection = MicConnection.WAITING)
            snapshot()
        }
    }

    fun kick(id: String) = submit { if (members.containsKey(id)) send("mic.kick", id) }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        worker.execute {
            send("room.close")
            socket?.close(1000, "room ended")
            clearMembers()
            factory?.dispose()
        }
        worker.shutdown()
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) = submit { send("create") }
        override fun onMessage(webSocket: WebSocket, text: String) = submit {
            runCatching { receive(JSONObject(text)) }.onFailure { failRoom("Lỗi dữ liệu kết nối phòng.") }
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = submit {
            if (joinUrl != null) failRoom("Phòng mic đã đóng.")
        }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = submit {
            failRoom("Mất kết nối máy chủ. Kiểm tra địa chỉ HTTPS và mạng.")
        }
    }

    private fun receive(msg: JSONObject) {
        val id = msg.optString("peer")
        when (msg.getString("type")) {
            "room.created" -> {
                val code = msg.getString("room")
                require(code.matches(ROOM_CODE))
                joinUrl = origin.newBuilder().fragment("room=$code").build().toString()
                snapshot()
            }
            "mic.pending" -> {
                if (id.isEmpty() || id in members || members.size >= 4) return
                members[id] = Member(WirelessMic(id, msg.getString("name").take(24)), mixer.add(id))
                snapshot()
            }
            "mic.left" -> {
                members.remove(id)?.let(::disposePeer)
                mixer.remove(id)
                snapshot()
            }
            "rtc.offer" -> members[id]?.let { offer(it, msg.getString("sdp")) }
            "rtc.ice" -> members[id]?.let { member ->
                val candidate = IceCandidate(if (msg.isNull("mid")) null else msg.getString("mid"),
                    msg.getInt("index"), msg.getString("candidate"))
                if (member.remoteDescription) member.peer?.addIceCandidate(candidate)
                else if (member.ice.size < 64) member.ice.add(candidate)
                Unit
            }
            "mic.status" -> members[id]?.let {
                it.info = it.info.copy(active = msg.getBoolean("active"))
                it.receiving = it.info.active
                if (!it.info.active) it.pcm.clear()
                snapshot()
            }
            "room.closed" -> failRoom("Phòng mic đã đóng.")
            "error" -> if (joinUrl == null) failRoom("Máy chủ chưa tạo được phòng.")
            else snapshot("Thao tác phòng chưa thành công.")
        }
    }

    private fun offer(member: Member, description: String) {
        val id = member.info.id
        if (member.peer != null || member.info.connection != MicConnection.WAITING) return
        val config = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.DISABLED
        }
        val peer = factory?.createPeerConnection(config, observer(member))
        if (peer == null) { lost(member); return }
        member.peer = peer
        peer.setAudioRecording(false)
        member.info = member.info.copy(connection = MicConnection.CONNECTING)
        snapshot()
        val observer = sdpObserver(member, onSet = {
            member.remoteDescription = true
            member.ice.forEach(peer::addIceCandidate)
            member.ice.clear()
            peer.createAnswer(sdpObserver(member, onCreate = { answer ->
                peer.setLocalDescription(sdpObserver(member, onSet = { send("rtc.answer", id, "sdp" to answer.description) }), answer)
            }), MediaConstraints())
        })
        peer.setRemoteDescription(observer, SessionDescription(SessionDescription.Type.OFFER, description))
    }

    private fun observer(member: Member) = object : PeerConnection.Observer {
        override fun onTrack(transceiver: RtpTransceiver) {
            val track = transceiver.receiver.track() as? AudioTrack ?: return
            memberEvent(member) {
                member.track?.removeSink(member.sink)
                member.track = track
                track.addSink(member.sink)
            }
        }
        override fun onConnectionChange(state: PeerConnection.PeerConnectionState) = memberEvent(member) {
            when (state) {
                PeerConnection.PeerConnectionState.CONNECTED -> {
                    member.info = member.info.copy(connection = MicConnection.CONNECTED)
                    snapshot()
                }
                PeerConnection.PeerConnectionState.FAILED -> { disposePeer(member); lost(member) }
                PeerConnection.PeerConnectionState.DISCONNECTED -> lost(member)
                else -> Unit
            }
        }
        override fun onIceCandidate(candidate: IceCandidate) = memberEvent(member) {
            send("rtc.ice", member.info.id, "candidate" to candidate.sdp,
                "mid" to candidate.sdpMid, "index" to candidate.sdpMLineIndex)
        }
        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onDataChannel(channel: DataChannel) { channel.dispose() }
        override fun onRenegotiationNeeded() = Unit
    }

    private fun sdpObserver(member: Member, onSet: () -> Unit = {}, onCreate: (SessionDescription) -> Unit = {}) =
        object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription) = memberEvent(member) { onCreate(description) }
            override fun onSetSuccess() = memberEvent(member, onSet)
            override fun onCreateFailure(error: String) = memberEvent(member) { disposePeer(member); lost(member) }
            override fun onSetFailure(error: String) = onCreateFailure(error)
        }

    private fun lost(member: Member) {
        member.pcm.clear()
        member.info = member.info.copy(connection = MicConnection.LOST)
        snapshot()
    }

    private fun disposePeer(member: Member) {
        member.track?.removeSink(member.sink)
        member.track = null
        member.peer?.dispose()
        member.peer = null
        member.pcm.clear()
    }

    private fun clearMembers() {
        for ((id, member) in members) { disposePeer(member); mixer.remove(id) }
        members.clear()
    }

    private fun failRoom(message: String) {
        joinUrl = null
        clearMembers()
        socket?.cancel()
        snapshot(message)
    }

    private fun snapshot(message: String? = null) = publish(WirelessRoom(joinUrl, members.values.map { it.info }, message))

    private fun send(type: String, peer: String? = null, vararg fields: Pair<String, Any?>): Boolean {
        val payload = JSONObject().put("type", type)
        if (peer != null) payload.put("peer", peer)
        for ((key, value) in fields) payload.put(key, value ?: JSONObject.NULL)
        return socket?.send(payload.toString()) == true
    }

    private fun memberEvent(member: Member, action: () -> Unit) = submit {
        if (members[member.info.id] === member && member.peer != null) action()
    }

    private fun submit(action: () -> Unit) {
        if (!closed.get()) runCatching { worker.execute { if (!closed.get()) action() } }
    }

    private class Member(var info: WirelessMic, val pcm: RemotePcm) {
        var peer: PeerConnection? = null
        var track: AudioTrack? = null
        var remoteDescription = false
        val ice = mutableListOf<IceCandidate>()
        @Volatile var receiving = false
        val sink = AudioTrackSink { data, bits, rate, channels, frames, _ ->
            if (receiving) pcm.offer(data, bits, rate, channels, frames)
        }
    }

    private companion object {
        val HTTP = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build()
        val ROOM_CODE = Regex("[A-Za-z0-9_-]{16}")
        var rtcInitialized = false

        @Synchronized
        fun ensureRtcInitialized(context: Context) {
            if (rtcInitialized) return
            PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions())
            rtcInitialized = true
        }
    }
}
