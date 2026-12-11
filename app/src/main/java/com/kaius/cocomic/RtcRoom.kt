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
import org.webrtc.RTCStatsReport
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal fun signalingOrigin(raw: String, allowLoopback: Boolean = false): HttpUrl? = raw.trim().toHttpUrlOrNull()?.takeIf {
    val localTest = allowLoopback && (it.host == "127.0.0.1" || it.host == "localhost")
    (it.isHttps || localTest) && it.encodedPath == "/" && it.query == null && it.fragment == null &&
        it.username.isEmpty() && it.password.isEmpty()
}

internal fun appSignalingOrigin(raw: String): HttpUrl? = signalingOrigin(raw, allowLoopback = BuildConfig.DEBUG)

internal enum class MicConnection { PENDING, WAITING, CONNECTING, CONNECTED, LOST }

internal data class WirelessMic(
    val id: String,
    val name: String,
    val connection: MicConnection = MicConnection.PENDING,
    val active: Boolean = false,
    val gain: Int = 100,
    val muted: Boolean = false,
    val preset: VoicePreset = VoicePreset.DRY,
    val rttMs: Int? = null,
    val lossPercent: Double? = null,
)

internal data class WirelessRoom(
    val joinUrl: String? = null,
    val mics: List<WirelessMic> = emptyList(),
    val message: String? = null,
    val reconnecting: Boolean = false,
    val qrMode: Boolean = false,
    val qrCreating: Boolean = false,
)

internal class RtcRoom(
    private val context: Context,
    private val origin: HttpUrl?,
    private val mixer: RemoteMixer,
    private val localServer: LanRoomServer? = null,
    private val publish: (WirelessRoom) -> Unit,
) {
    private val worker = ScheduledThreadPoolExecutor(1, ThreadFactory { Thread(it, "CocoMic WebRTC") }).apply {
        setExecuteExistingDelayedTasksAfterShutdownPolicy(false)
    }
    private val closed = AtomicBoolean()
    private val members = linkedMapOf<String, Member>()
    private var socket: WebSocket? = null
    private var factory: PeerConnectionFactory? = null
    private var joinUrl: String? = null
    private var roomId: String? = null
    private var resume: String? = null
    private var retries = 0
    private var reconnecting = false
    private val qrMode = origin == null
    private var qrPeer: String? = null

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
            if (qrMode) prepareQr() else connect()
            worker.scheduleWithFixedDelay({ if (!closed.get()) collectMetrics() }, 2, 2, TimeUnit.SECONDS)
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

    fun kick(id: String) = submit {
        if (qrMode) {
            remove(id)
            snapshot()
        } else if (members.containsKey(id)) send("mic.kick", id)
    }

    fun addQrMic() = submit {
        if (!qrMode) return@submit
        qrPeer?.let { cancelQr(it, null) }
        prepareQr()
    }

    fun acceptQr(code: String) = submit {
        val id = qrPeer ?: return@submit
        val member = members[id] ?: return@submit
        val peer = member.peer ?: return@submit
        if (joinUrl == null || member.negotiating) return@submit
        val answer = QrExchange.answer(code, id)
        if (answer == null) {
            snapshot("Mã trả lời không khớp với QR đang mở.")
            return@submit
        }
        member.negotiating = true
        peer.setRemoteDescription(sdpObserver(member, onSet = {
            qrPeer = null
            joinUrl = null
            member.negotiating = false
            member.remoteDescription = true
            val connection = if (member.info.connection == MicConnection.CONNECTED) MicConnection.CONNECTED
                else MicConnection.CONNECTING
            activity(member, true, connection)
            snapshot()
        }, onFailure = { cancelQr(id, "Không đọc được mã trả lời. Tạo QR mới để thử lại.") }),
            SessionDescription(SessionDescription.Type.ANSWER, answer))
    }

    private fun prepareQr() {
        if (qrPeer != null || members.size >= 4) return
        if (lanAddress(context) == null) {
            snapshot("Kết nối Wi-Fi hoặc bật điểm phát trước khi tạo QR.")
            return
        }
        val id = lanToken()
        val member = add(id, "Mic QR") ?: return
        qrPeer = id
        val peer = createPeer(member) ?: return cancelQr(id, "Không khởi tạo được mic QR.")
        if (peer.addTransceiver(org.webrtc.MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO,
                RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)) == null) {
            return cancelQr(id, "Không mở được đường thu mic QR.")
        }
        val failed = { cancelQr(id, "Không tạo được mã QR. Kiểm tra Wi-Fi rồi thử lại.") }
        peer.createOffer(sdpObserver(member, onCreate = { description ->
            peer.setLocalDescription(sdpObserver(member, onSet = {
                if (peer.iceGatheringState() == PeerConnection.IceGatheringState.COMPLETE) publishQr(member)
            }, onFailure = failed), description)
        }, onFailure = failed), MediaConstraints())
        worker.schedule({ if (!closed.get() && qrPeer == id && joinUrl == null) publishQr(member) }, 10, TimeUnit.SECONDS)
        worker.schedule({
            if (!closed.get() && qrPeer == id) cancelQr(id, "QR đã hết hạn. Tạo mã mới để ghép lại.")
        }, 3, TimeUnit.MINUTES)
        snapshot()
    }

    private fun publishQr(member: Member) {
        val id = member.info.id
        if (qrPeer != id || joinUrl != null) return
        val sdp = member.peer?.localDescription?.description
        val url = sdp?.let { QrExchange.offer(id, it) }
        if (url == null) {
            cancelQr(id, "Không tạo được QR vừa kích thước. Kiểm tra Wi-Fi rồi thử lại.")
            return
        }
        joinUrl = url
        snapshot()
    }

    private fun cancelQr(id: String, message: String?) {
        if (qrPeer != id) return
        qrPeer = null
        joinUrl = null
        remove(id)
        snapshot(message)
    }

    fun mute(id: String, muted: Boolean) = submit {
        val member = members[id] ?: return@submit
        level(member, member.info.copy(muted = muted))
    }

    fun gain(id: String, percent: Int) = submit {
        val member = members[id] ?: return@submit
        level(member, member.info.copy(gain = percent.coerceIn(0, MAX_WEB_MIC_GAIN)))
    }

    fun preset(id: String, preset: VoicePreset) = submit {
        val member = members[id] ?: return@submit
        member.pcm.preset = preset
        member.info = member.info.copy(preset = preset)
        snapshot()
    }

    private fun level(member: Member, info: WirelessMic) {
        member.info = info
        member.pcm.gain = if (info.muted) 0f else info.gain / 100f
        snapshot()
    }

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

    private fun connect() {
        val request = Request.Builder().url(requireNotNull(origin).newBuilder().encodedPath("/ws").build())
        localServer?.let { request.header(LanRoomServer.HOST_HEADER, it.hostToken) }
        socket = (localServer?.client ?: HTTP).newWebSocket(request.build(), listener)
    }

    private val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) = submit {
            if (socket !== webSocket) return@submit
            if (resume == null) send("create") else send("room.resume", null, "room" to roomId, "resume" to resume)
        }
        override fun onMessage(webSocket: WebSocket, text: String) = submit {
            if (socket !== webSocket) return@submit
            runCatching { receive(JSONObject(text)) }.onFailure { failRoom("Lỗi dữ liệu kết nối phòng.") }
        }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = submit {
            interrupted(webSocket)
        }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = submit {
            interrupted(webSocket)
        }
    }

    private fun receive(msg: JSONObject) {
        val id = msg.optString("peer")
        when (msg.getString("type")) {
            "room.created" -> {
                val code = msg.getString("room")
                require(code.matches(ROOM_CODE))
                roomId = code
                resume = msg.getString("resume")
                joinUrl = requireNotNull(origin).newBuilder().fragment("room=$code").build().toString()
                snapshot()
            }
            "room.resumed" -> {
                retries = 0
                reconnecting = false
                val peers = msg.getJSONArray("mics")
                val ids = (0 until peers.length()).map { peers.getJSONObject(it).getString("peer") }.toSet()
                for (missing in members.keys - ids) remove(missing)
                for (index in 0 until peers.length()) {
                    val info = peers.getJSONObject(index)
                    val member = add(info.getString("peer"), info.getString("name")) ?: continue
                    val connection = if (member.peer == null && info.getBoolean("admitted")) MicConnection.WAITING else member.info.connection
                    activity(member, info.getBoolean("active"), connection)
                }
                snapshot()
            }
            "mic.pending" -> {
                add(id, msg.getString("name"))
                snapshot()
            }
            "mic.left" -> {
                remove(id)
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
                activity(it, msg.getBoolean("active"))
                snapshot()
            }
            "room.closed" -> failRoom("Phòng mic đã đóng.")
            "error" -> if (joinUrl == null || msg.optString("code") == "room_missing") failRoom("Máy chủ chưa tạo được hoặc phòng đã hết hạn.")
            else snapshot("Thao tác phòng chưa thành công.")
        }
    }

    private fun offer(member: Member, description: String) {
        val id = member.info.id
        if (member.info.connection == MicConnection.PENDING || member.negotiating) return
        val peer = member.peer ?: createPeer(member) ?: run { lost(member); return }
        member.negotiating = true
        member.remoteDescription = false
        member.info = member.info.copy(connection = MicConnection.CONNECTING)
        snapshot()
        val observer = sdpObserver(member, onSet = {
            member.remoteDescription = true
            member.ice.forEach(peer::addIceCandidate)
            member.ice.clear()
            peer.createAnswer(sdpObserver(member, onCreate = { answer ->
                peer.setLocalDescription(sdpObserver(member, onSet = {
                    send("rtc.answer", id, "sdp" to answer.description)
                    member.outgoingIce.forEach { sendCandidate(id, it) }
                    member.outgoingIce.clear()
                    member.negotiating = false
                }), answer)
            }), MediaConstraints())
        })
        peer.setRemoteDescription(observer, SessionDescription(SessionDescription.Type.OFFER, description))
    }

    private fun createPeer(member: Member): PeerConnection? {
        val config = PeerConnection.RTCConfiguration(emptyList()).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            tcpCandidatePolicy = PeerConnection.TcpCandidatePolicy.DISABLED
        }
        return factory?.createPeerConnection(config, observer(member))?.also {
            member.peer = it
            it.setAudioRecording(false)
        }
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
                PeerConnection.PeerConnectionState.FAILED, PeerConnection.PeerConnectionState.DISCONNECTED -> lost(member)
                else -> Unit
            }
        }
        override fun onIceCandidate(candidate: IceCandidate) = memberEvent(member) {
            if (qrMode) return@memberEvent
            if (member.negotiating && member.outgoingIce.size < 64) member.outgoingIce.add(candidate)
            else sendCandidate(member.info.id, candidate)
        }
        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) = memberEvent(member) {
            if (qrMode && state == PeerConnection.IceGatheringState.COMPLETE) publishQr(member)
        }
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onDataChannel(channel: DataChannel) { channel.dispose() }
        override fun onRenegotiationNeeded() = Unit
    }

    private fun sdpObserver(member: Member, onSet: () -> Unit = {}, onCreate: (SessionDescription) -> Unit = {},
        onFailure: () -> Unit = { disposePeer(member); lost(member) }) =
        object : SdpObserver {
            override fun onCreateSuccess(description: SessionDescription) = memberEvent(member) { onCreate(description) }
            override fun onSetSuccess() = memberEvent(member, onSet)
            override fun onCreateFailure(error: String) = memberEvent(member, onFailure)
            override fun onSetFailure(error: String) = onCreateFailure(error)
        }

    private fun lost(member: Member) {
        member.pcm.clear()
        member.info = member.info.copy(connection = MicConnection.LOST, rttMs = null, lossPercent = null)
        snapshot()
    }

    private fun collectMetrics() {
        for (member in members.values) {
            if (member.info.connection != MicConnection.CONNECTED) continue
            member.peer?.getStats { report -> memberEvent(member) { metrics(member, report) } }
        }
    }

    private fun metrics(member: Member, report: RTCStatsReport) {
        if (member.info.connection != MicConnection.CONNECTED) return
        val stats = report.statsMap
        val selectedId = stats.values.firstOrNull { it.type == "transport" }?.members?.get("selectedCandidatePairId") as? String
        val route = selectedId?.let(stats::get) ?: stats.values.firstOrNull {
            it.type == "candidate-pair" && it.members["state"] == "succeeded" && it.members["nominated"] == true
        }
        val rtt = (route?.members?.get("currentRoundTripTime") as? Number)?.toDouble()
            ?.takeIf { it.isFinite() && it >= 0.0 }?.let { (it * 1_000).toInt() }
        val audio = stats.values.firstOrNull { it.type == "inbound-rtp" && it.members["kind"] == "audio" }?.members
        val received = (audio?.get("packetsReceived") as? Number)?.toDouble()?.coerceAtLeast(0.0)
        val lost = (audio?.get("packetsLost") as? Number)?.toDouble()?.coerceAtLeast(0.0)
        val loss = if (received != null && lost != null && received + lost > 0) lost * 100 / (received + lost) else null
        val updated = member.info.copy(rttMs = rtt, lossPercent = loss)
        if (updated != member.info) { member.info = updated; snapshot() }
    }

    private fun disposePeer(member: Member) {
        member.track?.removeSink(member.sink)
        member.track = null
        member.peer?.dispose()
        member.peer = null
        member.remoteDescription = false
        member.negotiating = false
        member.outgoingIce.clear()
        member.ice.clear()
        member.pcm.clear()
    }

    private fun clearMembers() {
        for ((id, member) in members) { disposePeer(member); mixer.remove(id) }
        members.clear()
    }

    private fun add(id: String, name: String): Member? {
        members[id]?.let { return it }
        if (!id.matches(ROOM_CODE) || members.size >= 4) return null
        return Member(WirelessMic(id, name.take(24)), mixer.add(id)).also { members[id] = it }
    }

    private fun remove(id: String) {
        members.remove(id)?.let(::disposePeer)
        mixer.remove(id)
    }

    private fun activity(member: Member, enabled: Boolean, connection: MicConnection = member.info.connection) {
        member.info = member.info.copy(active = enabled, connection = connection)
        member.receiving = enabled
        member.pcm.active = enabled
        if (!enabled) member.pcm.clear()
    }

    private fun sendCandidate(id: String, candidate: IceCandidate) {
        send("rtc.ice", id, "candidate" to candidate.sdp, "mid" to candidate.sdpMid, "index" to candidate.sdpMLineIndex)
    }

    private fun interrupted(webSocket: WebSocket) {
        if (socket !== webSocket) return
        socket = null
        if (resume == null || retries >= 4) {
            failRoom("Mất kết nối máy chủ. Kiểm tra địa chỉ HTTPS và mạng.")
            return
        }
        reconnecting = true
        snapshot()
        val delay = 1L shl retries++
        worker.schedule({ if (!closed.get() && socket == null) connect() }, delay, TimeUnit.SECONDS)
    }

    private fun failRoom(message: String) {
        reconnecting = false
        joinUrl = null
        clearMembers()
        val failed = socket
        socket = null
        failed?.cancel()
        snapshot(message)
    }

    private fun snapshot(message: String? = null) {
        val status = message ?: if (reconnecting) "Đang kết nối lại máy chủ…" else null
        publish(WirelessRoom(joinUrl, members.values.filter { it.info.id != qrPeer }.map { it.info },
            status, reconnecting, qrMode, qrPeer != null && joinUrl == null))
    }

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
        init { pcm.active = false }
        var peer: PeerConnection? = null
        var track: AudioTrack? = null
        var remoteDescription = false
        var negotiating = false
        val ice = mutableListOf<IceCandidate>()
        val outgoingIce = mutableListOf<IceCandidate>()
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
