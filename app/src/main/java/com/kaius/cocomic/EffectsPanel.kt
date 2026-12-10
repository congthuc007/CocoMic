package com.kaius.cocomic

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun EffectsPanel(config: VoiceEffects, onChange: (VoiceEffects) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Hiệu ứng giọng hát", style = MaterialTheme.typography.titleMedium)
            PresetPicker(config.preset, "Chọn hiệu ứng") { selected ->
                onChange(VoiceEffects(selected, feedbackGuard = config.feedbackGuard))
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(config.feedbackGuard, { onChange(config.copy(feedbackGuard = it)) })
                Text("Giảm hú")
            }
            OutlinedButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "Thu gọn tùy chỉnh" else "Tùy chỉnh EQ và vang")
            }
            if (expanded) {
                EffectSlider("Echo", config.echo, 0..70, "%") { onChange(config.copy(preset = VoicePreset.CUSTOM, echo = it)) }
                EffectSlider("Reverb", config.reverb, 0..70, "%") { onChange(config.copy(preset = VoicePreset.CUSTOM, reverb = it)) }
                EffectSlider("Bass", config.bass, -6..6, " dB") { onChange(config.copy(preset = VoicePreset.CUSTOM, bass = it)) }
                EffectSlider("Mid", config.mid, -6..6, " dB") { onChange(config.copy(preset = VoicePreset.CUSTOM, mid = it)) }
                EffectSlider("Treble", config.treble, -6..6, " dB") { onChange(config.copy(preset = VoicePreset.CUSTOM, treble = it)) }
            }
        }
    }
}

@Composable
internal fun PresetPicker(preset: VoicePreset, label: String, onChange: (VoicePreset) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) { Text("$label · ${preset.label}") }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            for (option in VoicePreset.entries) {
                if (option == VoicePreset.CUSTOM) continue
                DropdownMenuItem(text = { Text(option.label) }, onClick = { open = false; onChange(option) })
            }
        }
    }
}

@Composable
private fun EffectSlider(label: String, applied: Int, range: IntRange, unit: String, onChange: (Int) -> Unit) {
    var value by remember(applied) { mutableIntStateOf(applied) }
    Text("$label $value$unit")
    Slider(value.toFloat(), { value = it.roundToInt() }, valueRange = range.first.toFloat()..range.last.toFloat(),
        onValueChangeFinished = { onChange(value) })
}
