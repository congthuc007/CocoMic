package com.kaius.cocomic

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private var selected by mutableStateOf(Output.SPEAKER)
    private var pendingStart by mutableStateOf(false)
    private var gain by mutableIntStateOf(DEFAULT_GAIN)
    private var webGain by mutableIntStateOf(DEFAULT_WEB_GAIN)
    private var notice by mutableStateOf<String?>(null)
    private var serverAddress by mutableStateOf("")
    private var serverCheckTarget by mutableStateOf<HttpUrl?>(null)
    private var serverCheckResult by mutableStateOf<RoomServerCheck?>(null)
    private var includeHostMic by mutableStateOf(false)
    private var roomMode by mutableStateOf(RoomMode.WIFI)
    private var pendingRoomOrigin: HttpUrl? = null
    private var pendingLanRoom = false
    private var pendingQrRoom = false

    private val qrScanner = registerForActivityResult(ScanContract()) { result ->
        result.contents?.let(::acceptQr)
    }

    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startPendingMic() else {
            pendingStart = false
            pendingRoomOrigin = null
            pendingLanRoom = false
            pendingQrRoom = false
            notice = "Cần cấp quyền mic cho CocoMic trong Cài đặt Android."
        }
    }
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted && MicService.current.value.session != Session.IDLE) {
            startService(MicService.command(this, MicService.REFRESH_NOTIFICATION))
        }
    }
    private val overlayPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (Settings.canDrawOverlays(this) && MicService.current.value.session == Session.RUNNING) toggleOverlay()
        else if (!Settings.canDrawOverlays(this)) notice = "Chưa có quyền hiển thị nút nổi. Có thể dùng điều khiển trong thông báo."
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        serverAddress = savedInstanceState?.getString(MicService.ORIGIN)
            ?: getPreferences(MODE_PRIVATE).getString(MicService.ORIGIN, "").orEmpty()
        includeHostMic = savedInstanceState?.getBoolean("include_host_mic") ?: false
        roomMode = savedInstanceState?.getString("room_mode")?.let(RoomMode::valueOf) ?: RoomMode.WIFI
        pendingLanRoom = savedInstanceState?.getBoolean("pending_lan_room") ?: false
        pendingQrRoom = savedInstanceState?.getBoolean("pending_qr_room") ?: false
        pendingRoomOrigin = savedInstanceState?.getString("pending_room")?.let(::appSignalingOrigin)
        val session = MicService.current.value
        selected = session.output ?: savedInstanceState?.getString(MicService.ROUTE)?.let(Output::valueOf) ?: Output.SPEAKER
        pendingStart = savedInstanceState?.getBoolean("permission_pending") ?: false
        gain = if (!session.webOnly && session.session != Session.IDLE) session.gain
        else savedInstanceState?.getInt(MicService.GAIN, DEFAULT_GAIN) ?: session.gain.takeUnless { session.webOnly } ?: DEFAULT_GAIN
        webGain = if (session.webOnly) session.gain else savedInstanceState?.getInt("web_gain", DEFAULT_WEB_GAIN) ?: DEFAULT_WEB_GAIN
        volumeControlStream = AudioManager.STREAM_MUSIC

        setContent {
            val state by MicService.current.collectAsState()
            val idle = state.session == Session.IDLE
            LaunchedEffect(serverCheckTarget, idle) {
                val target = serverCheckTarget ?: return@LaunchedEffect
                if (!idle) {
                    serverCheckTarget = null
                    return@LaunchedEffect
                }
                val check = checkRoomServer(target)
                if (serverCheckTarget != target || MicService.current.value.session != Session.IDLE) return@LaunchedEffect
                serverCheckResult = check
                serverCheckTarget = null
                if (check == RoomServerCheck.READY) rememberServer(target)
            }
            val running = state.session == Session.RUNNING
            val micGain = if (idle) gain else state.gain
            val route = state.output ?: selected
            val info = state.diagnostics
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFBCFF00), background = Color(0xFF1C081B))) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(
                        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text("CocoMic", style = MaterialTheme.typography.displaySmall)
                        Text("Đầu ra cần thử", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Output.entries.forEach { option ->
                                FilterChip(selected = route == option, enabled = idle && !pendingStart,
                                    onClick = { selected = option }, label = { Text(option.label) })
                            }
                        }
                        Text(if (route == Output.SPEAKER) "Chọn loa điện thoại trong đầu ra media của Android."
                            else "Ghép loa Bluetooth và chọn loa làm đầu ra media của Android.")
                        if (route == Output.BLUETOOTH) {
                            OutlinedButton(onClick = { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }) {
                                Text("Cài đặt Bluetooth")
                            }
                        }
                        Button(
                            enabled = !pendingStart && state.session != Session.STOPPING,
                            onClick = {
                                if (idle) requestMic() else startService(MicService.command(this@MainActivity, MicService.STOP))
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(when (state.session) {
                                Session.IDLE -> if (pendingStart) "Đang mở mic…" else "Bật mic"
                                Session.STOPPING -> "Đang tắt mic…"
                                else -> if (state.room == null) "Tắt mic" else "Đóng phòng"
                            })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(enabled = running && (!state.muted || info.routeReady),
                                onClick = {
                                    val action = if (state.muted) MicService.UNMUTE else MicService.MUTE
                                    startService(MicService.command(this@MainActivity, action))
                                }) {
                                Text(if (state.muted) "Bỏ tắt tiếng" else "Tắt tiếng")
                            }
                            OutlinedButton(onClick = ::openYouTube, enabled = !pendingStart && state.session != Session.STARTING) {
                                Text("Mở YouTube")
                            }
                        }
                        if (running) OutlinedButton(onClick = ::toggleOverlay) {
                            Text(if (state.overlay) "Ẩn nút nổi" else "Hiện nút nổi khi hát")
                        }
                        if (idle) RoomSetup(serverAddress, roomMode, {
                            roomMode = it
                            serverCheckTarget = null
                            serverCheckResult = null
                        }, !pendingStart, includeHostMic, ::editServer,
                            { includeHostMic = it }, ::startRoom, serverCheckTarget != null, serverCheckResult, ::checkServer)
                        Text("Mức giọng hát $micGain%", style = MaterialTheme.typography.titleMedium)
                        Slider(value = micGain.toFloat(), valueRange = 0f..100f,
                            enabled = idle || running,
                            onValueChange = { value ->
                                val next = value.roundToInt()
                                if (next != micGain) {
                                    if (state.webOnly) webGain = next else gain = next
                                    if (running) startService(MicService.command(this@MainActivity, MicService.GAIN)
                                        .putExtra(MicService.GAIN, next))
                                }
                            })
                        Text("Để âm lượng media thấp khi thử, rồi tăng dần nếu không hú.")
                        state.room?.let { room ->
                            RoomPanel(room, state.lanTrust, state.iphoneSetupUrl, ::toggleIphoneSetup,
                                ::shareCertificate, ::shareRoom, { commandPeer(MicService.ADMIT, it) },
                                { commandPeer(MicService.KICK, it) }, ::mutePeer, ::adjustPeerGain, ::setPeerPreset,
                                { startService(MicService.command(this@MainActivity, MicService.ADD_QR_MIC)) },
                                ::scanQr, ::acceptQr)
                        }
                        if (running) EffectsPanel(state.effects) { startService(MicService.effects(this@MainActivity, it)) }
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Chẩn đoán âm thanh", style = MaterialTheme.typography.titleMedium)
                                Text("Mic đang dùng: ${info.input ?: "—"}")
                                Text("Đầu ra thực tế: ${info.output ?: "—"}")
                                Text(when {
                                    idle -> "Mic đã tắt"
                                    !running -> "Đang chuyển trạng thái"
                                    state.muteReason == MuteReason.ROUTE_CHANGED && !info.routeReady ->
                                        "Đường âm thanh đã đổi. Chọn lại đầu ra trên Android."
                                    state.muteReason == MuteReason.ROUTE_CHANGED ->
                                        "Đầu ra đã sẵn sàng. Bỏ tắt tiếng để hát."
                                    !info.routeReady -> "Đang im lặng vì đầu vào hoặc đầu ra chưa đúng."
                                    state.muted || state.gain == 0 -> "Đang tắt tiếng"
                                    state.waitingForWebMic -> "Đang chờ mic web phát"
                                    else -> "Đang phát giọng hát"
                                })
                                LinearProgressIndicator(progress = { info.inputPeak.coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth())
                                val timing = info.latency
                                Text(when {
                                    timing != null -> String.format(Locale.getDefault(),
                                        "Độ trễ mic máy ước tính: %.1f ms\nTrung vị: %.1f ms (%d mẫu)",
                                        timing.latestMs, timing.medianMs, timing.count)
                                    state.room != null -> "Đo độ trễ đến loa bằng cách thu hai tiếng gõ trên máy khác."
                                    else -> "Độ trễ ước tính: chưa có timestamp hợp lệ"
                                })
                                Text("Lần thiếu mẫu ở đầu ra: ${info.underruns}")
                                if (measurementOrigin(state) != null) {
                                    OutlinedButton(onClick = ::openAcousticMeasurement) {
                                        Text(if (state.lanTrust != null) "Chia sẻ trang đo âm học" else "Mở trang đo âm học")
                                    }
                                }
                            }
                        }
                        (notice ?: state.message)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                        Text(stringResource(R.string.author_signature),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(MicService.ROUTE, selected.name)
        outState.putInt(MicService.GAIN, gain)
        outState.putInt("web_gain", webGain)
        outState.putString(MicService.ORIGIN, serverAddress)
        outState.putBoolean("include_host_mic", includeHostMic)
        outState.putString("room_mode", roomMode.name)
        outState.putBoolean("pending_lan_room", pendingLanRoom)
        outState.putBoolean("pending_qr_room", pendingQrRoom)
        outState.putString("pending_room", pendingRoomOrigin?.toString())
        outState.putBoolean("permission_pending", pendingStart)
        super.onSaveInstanceState(outState)
    }

    private fun requestMic(origin: HttpUrl? = null, hostLan: Boolean = false, qrMode: Boolean = false) {
        notice = null
        pendingStart = true
        pendingRoomOrigin = origin
        pendingLanRoom = hostLan
        pendingQrRoom = qrMode
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startPendingMic()
        else microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun startPendingMic() {
        val origin = pendingRoomOrigin
        val hostLan = pendingLanRoom
        val qrMode = pendingQrRoom
        pendingRoomOrigin = null
        pendingLanRoom = false
        pendingQrRoom = false
        startMic(origin, localInRoom = origin != null || hostLan || qrMode, hostLan = hostLan, qrMode = qrMode)
    }

    private fun startRoom() {
        notice = null
        if (roomMode == RoomMode.QR) {
            if (includeHostMic) requestMic(qrMode = true) else startMic(null, qrMode = true)
            return
        }
        if (roomMode == RoomMode.WIFI) {
            if (includeHostMic) requestMic(hostLan = true) else startMic(null, hostLan = true)
            return
        }
        val origin = appSignalingOrigin(serverAddress)
        if (origin == null) {
            serverCheckResult = RoomServerCheck.INVALID_ADDRESS
            return
        }
        rememberServer(origin)
        if (includeHostMic) requestMic(origin) else startMic(origin)
    }

    private fun editServer(address: String) {
        serverCheckTarget = null
        serverCheckResult = null
        serverAddress = address
    }

    private fun checkServer() {
        notice = null
        val origin = appSignalingOrigin(serverAddress)
        serverCheckResult = if (origin == null) RoomServerCheck.INVALID_ADDRESS else null
        serverCheckTarget = origin
    }

    private fun rememberServer(origin: HttpUrl) {
        serverAddress = origin.toString()
        getPreferences(MODE_PRIVATE).edit().putString(MicService.ORIGIN, serverAddress).apply()
    }

    private fun measurementOrigin(state: MicState): HttpUrl? =
        if (state.room?.qrMode == true) null
        else state.room?.joinUrl?.toHttpUrlOrNull() ?: if (state.lanTrust == null) appSignalingOrigin(serverAddress) else null

    private fun openAcousticMeasurement() {
        val origin = measurementOrigin(MicService.current.value) ?: return
        val page = origin.newBuilder().encodedPath("/latency").fragment(null).build()
        if (MicService.current.value.lanTrust != null) {
            shareLink(page.toString(), "Chia sẻ trang đo âm học")
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page.toString())))
        } catch (_: ActivityNotFoundException) {
            notice = "Chưa tìm thấy trình duyệt để mở trang đo âm học."
        }
    }

    private fun commandPeer(action: String, id: String) {
        startService(MicService.command(this, action).putExtra(MicService.PEER, id))
    }

    private fun mutePeer(id: String, muted: Boolean) {
        startService(MicService.command(this, MicService.PEER_MUTE)
            .putExtra(MicService.PEER, id).putExtra(MicService.PEER_MUTE, muted))
    }

    private fun adjustPeerGain(id: String, gain: Int) {
        startService(MicService.command(this, MicService.PEER_GAIN)
            .putExtra(MicService.PEER, id).putExtra(MicService.PEER_GAIN, gain))
    }

    private fun setPeerPreset(id: String, preset: VoicePreset) {
        startService(MicService.command(this, MicService.PEER_PRESET)
            .putExtra(MicService.PEER, id).putExtra(MicService.PEER_PRESET, preset.name))
    }

    private fun shareRoom(link: String) = shareLink(link, "Chia sẻ phòng CocoMic")

    private fun toggleIphoneSetup(open: Boolean) {
        notice = null
        val action = if (open) MicService.OPEN_IPHONE_SETUP else MicService.CLOSE_IPHONE_SETUP
        startService(MicService.command(this, action))
    }

    private fun scanQr() {
        qrScanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            .setPrompt("Đưa QR trả lời trên máy phụ vào khung")
            .setBeepEnabled(false).setOrientationLocked(false))
    }

    private fun acceptQr(code: String) {
        val room = MicService.current.value.room
        if (room?.qrMode != true || room.joinUrl == null) return
        if (code.length > QrExchange.MAX_CODE || !code.trimStart().startsWith(QrExchange.ANSWER_PREFIX)) {
            notice = "Hãy quét mã trả lời do trang mic CocoMic hiển thị."
            return
        }
        notice = null
        startService(MicService.command(this, MicService.ACCEPT_QR).putExtra(MicService.QR_ANSWER, code))
    }

    private fun shareLink(link: String, title: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
        startActivity(Intent.createChooser(send, title))
    }

    private fun shareCertificate(trust: LanTrust, iphone: Boolean) {
        try {
            val folder = File(cacheDir, "lan-certificates").apply { mkdirs() }
            val name = if (iphone) "CocoMic-LAN.mobileconfig" else "CocoMic-LAN.cer"
            val mime = if (iphone) "application/x-apple-aspen-config" else "application/x-x509-ca-cert"
            val file = File(folder, name).apply { writeBytes(if (iphone) trust.appleProfile else trust.certificate) }
            val uri = FileProvider.getUriForFile(this, "$packageName.lan-certificates", file)
            val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(send, "Gửi chứng chỉ CocoMic"))
        } catch (_: Exception) {
            notice = "Không chia sẻ được chứng chỉ CocoMic trên thiết bị này."
        }
    }

    private fun toggleOverlay() {
        notice = null
        if (Settings.canDrawOverlays(this) || MicService.current.value.overlay) {
            startService(MicService.command(this, MicService.OVERLAY))
        } else {
            val page = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            try {
                overlayPermission.launch(page)
            } catch (_: ActivityNotFoundException) {
                notice = "Máy này chưa mở được trang cấp quyền nút nổi. Dùng thông báo để điều khiển mic."
            }
        }
    }

    private fun startMic(origin: HttpUrl?, localInRoom: Boolean = false, hostLan: Boolean = false, qrMode: Boolean = false) {
        pendingStart = false
        try {
            val webOnly = (origin != null || hostLan || qrMode) && !localInRoom
            MicService.start(this, selected, if (webOnly) webGain else gain, origin, localInRoom, hostLan, qrMode)
        } catch (error: IllegalStateException) {
            notice = "Không khởi động được mic. Hãy mở lại CocoMic rồi thử lại."
            return
        } catch (error: SecurityException) {
            notice = "Android chưa cho phép mở mic. Kiểm tra quyền rồi thử lại."
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun openYouTube() {
        notice = null
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/")).setPackage("com.google.android.youtube")
        try {
            startActivity(intent)
        } catch (error: ActivityNotFoundException) {
            notice = "Chưa tìm thấy ứng dụng YouTube trên máy."
        }
    }
}
