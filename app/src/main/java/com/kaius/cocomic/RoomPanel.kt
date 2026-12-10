package com.kaius.cocomic

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp

@Composable
internal fun RoomSetup(address: String, enabled: Boolean, onAddress: (String) -> Unit, onCreate: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Mic không dây", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(address, onAddress, modifier = Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Máy chủ HTTPS") }, enabled = enabled,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            Button(onClick = onCreate, enabled = enabled && address.isNotBlank()) { Text("Tạo phòng") }
        }
    }
}

@Composable
internal fun RoomPanel(room: WirelessRoom, share: (String) -> Unit, admit: (String) -> Unit, kick: (String) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Phòng mic không dây", style = MaterialTheme.typography.titleMedium)
            room.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            val link = room.joinUrl
            if (link != null) {
                OutlinedButton(onClick = { share(link) }) { Text("Chia sẻ liên kết") }
                if (room.mics.isEmpty()) Text("Đang chờ điện thoại khác vào phòng.")
            } else if (room.message == null) Text("Đang kết nối máy chủ…")
            for (mic in room.mics) {
                val status = when (mic.connection) {
                    MicConnection.PENDING -> "Chờ chấp nhận"
                    MicConnection.WAITING -> "Chờ bật mic"
                    MicConnection.CONNECTING -> "Đang nối mic"
                    MicConnection.CONNECTED -> if (mic.active) "Đang phát" else "Mic đang tắt"
                    MicConnection.LOST -> "Mất kết nối"
                }
                Text("${mic.name} · $status")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (mic.connection == MicConnection.PENDING) {
                        Button(onClick = { admit(mic.id) }) { Text("Chấp nhận") }
                    }
                    OutlinedButton(onClick = { kick(mic.id) }) {
                        Text(if (mic.connection == MicConnection.PENDING) "Từ chối" else "Ngắt mic")
                    }
                }
            }
        }
    }
}
