package com.kaius.cocomic

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.util.Locale
import kotlin.math.roundToInt

@Composable
internal fun RoomSetup(address: String, localMode: Boolean, onMode: (Boolean) -> Unit,
    enabled: Boolean, includeLocal: Boolean, onAddress: (String) -> Unit,
    onLocal: (Boolean) -> Unit, onCreate: () -> Unit, checking: Boolean, check: RoomServerCheck?, onCheck: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Mic không dây", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = localMode, enabled = enabled, onClick = { onMode(true) },
                    label = { Text("Cùng Wi-Fi") })
                FilterChip(selected = !localMode, enabled = enabled, onClick = { onMode(false) },
                    label = { Text("Máy chủ riêng") })
            }
            if (localMode) Text("Kết nối máy phụ vào cùng Wi-Fi hoặc điểm phát của máy này.")
            else OutlinedTextField(address, onAddress, modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Máy chủ HTTPS") }, enabled = enabled,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()
                .toggleable(value = includeLocal, enabled = enabled, role = Role.Checkbox, onValueChange = onLocal)
                .padding(vertical = 8.dp)) {
                Checkbox(checked = includeLocal, onCheckedChange = null, enabled = enabled,
                    modifier = Modifier.padding(end = 10.dp))
                Text("Dùng thêm mic máy chính")
            }
            if (!localMode) OutlinedButton(onClick = onCheck, enabled = enabled && !checking && address.isNotBlank()) {
                Text("Kiểm tra máy chủ")
            }
            if (!localMode && (checking || check != null)) {
                Text(
                    if (checking) "Đang kiểm tra máy chủ…" else check?.message.orEmpty(),
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = if (checking || check == RoomServerCheck.READY) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.error,
                )
            }
            Button(onClick = onCreate, enabled = enabled && (localMode || (!checking && address.isNotBlank()))) {
                Text("Tạo phòng")
            }
        }
    }
}

@Composable
internal fun RoomPanel(room: WirelessRoom, trust: LanTrust?, iphoneSetupUrl: String?,
    onIphoneSetup: (Boolean) -> Unit, shareCertificate: (LanTrust, Boolean) -> Unit,
    share: (String) -> Unit, admit: (String) -> Unit, kick: (String) -> Unit,
    mute: (String, Boolean) -> Unit, gain: (String, Int) -> Unit, preset: (String, VoicePreset) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Phòng mic không dây", style = MaterialTheme.typography.titleMedium)
            room.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            val link = room.joinUrl
            if (link != null) {
                val qr = remember(link) { runCatching { createRoomQr(link) }.getOrNull() }
                if (qr != null) Image(qr, contentDescription = "Mã QR vào phòng CocoMic", Modifier.size(184.dp))
                OutlinedButton(onClick = { share(link) }) { Text("Chia sẻ liên kết") }
                trust?.let {
                    Text("Lần đầu, cài chứng chỉ trên máy phụ để mở phòng qua HTTPS.")
                    Text("Tên chứng chỉ: ${it.name}", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { onIphoneSetup(true) }) { Text("QR cài iPhone") }
                    OutlinedButton(onClick = { shareCertificate(it, false) }) { Text("Gửi chứng chỉ Android") }
                    TextButton(onClick = { shareCertificate(it, true) }) { Text("Chia sẻ tệp hồ sơ iPhone") }
                }
                if (room.mics.isEmpty()) Text("Đang chờ điện thoại khác vào phòng.")
            } else if (room.message == null) Text("Đang kết nối máy chủ…")
            for (mic in room.mics) key(mic.id) { MicControls(mic, admit, kick, mute, gain, preset) }
        }
    }
    if (trust != null && iphoneSetupUrl != null) {
        AlertDialog(
            onDismissRequest = { onIphoneSetup(false) },
            title = { Text("QR cài iPhone") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val qr = remember(iphoneSetupUrl) { createRoomQr(iphoneSetupUrl) }
                    Image(qr, contentDescription = "Mã QR tải hồ sơ HTTPS trên iPhone", Modifier.size(184.dp))
                    Text("Quét bằng Camera iPhone, mở Safari và tải hồ sơ. QR có hiệu lực 10 phút trên Wi-Fi tin cậy.")
                    Text("Chứng chỉ: ${trust.name}")
                    Text("SHA-256: ${trust.fingerprint}", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { onIphoneSetup(false) }) { Text("Đóng QR") } },
        )
    }
}

@Composable
private fun MicControls(mic: WirelessMic, admit: (String) -> Unit, kick: (String) -> Unit,
    mute: (String, Boolean) -> Unit, gain: (String, Int) -> Unit, preset: (String, VoicePreset) -> Unit) {
    val pending = mic.connection == MicConnection.PENDING
    val status = when (mic.connection) {
        MicConnection.PENDING -> "Chờ chấp nhận"
        MicConnection.WAITING -> "Chờ bật mic"
        MicConnection.CONNECTING -> "Đang nối mic"
        MicConnection.CONNECTED -> if (mic.muted || !mic.active) "Mic đang tắt tiếng" else "Đang phát"
        MicConnection.LOST -> "Mất đường truyền"
    }
    Text("${mic.name} · $status", style = MaterialTheme.typography.titleSmall)
    if (mic.rttMs != null || mic.lossPercent != null) {
        val rtt = mic.rttMs?.let { "$it ms" } ?: "—"
        val loss = mic.lossPercent?.let { String.format(Locale.getDefault(), "%.1f%%", it) } ?: "—"
        Text("RTT $rtt · Mất gói $loss", style = MaterialTheme.typography.bodySmall)
    }
    if (!pending) {
        var level by remember(mic.gain) { mutableIntStateOf(mic.gain) }
        Text("Mức giọng $level%")
        Slider(level.toFloat(), { level = it.roundToInt() }, valueRange = 0f..100f,
            onValueChangeFinished = { gain(mic.id, level) })
        PresetPicker(mic.preset, "Hiệu ứng mic") { preset(mic.id, it) }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (pending) Button(onClick = { admit(mic.id) }) { Text("Chấp nhận") }
        else OutlinedButton(onClick = { mute(mic.id, !mic.muted) }) {
            Text(if (mic.muted) "Bỏ tắt tiếng" else "Tắt tiếng")
        }
        OutlinedButton(onClick = { kick(mic.id) }) { Text(if (pending) "Từ chối" else "Ngắt mic") }
    }
}

private fun createRoomQr(link: String): androidx.compose.ui.graphics.ImageBitmap {
    val size = 300
    val code = QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, size, size)
    val pixels = IntArray(size * size) { index ->
        if (code[index % size, index / size]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888).asImageBitmap()
}
