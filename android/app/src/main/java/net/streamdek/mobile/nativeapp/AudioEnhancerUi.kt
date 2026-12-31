package net.streamdek.mobile.nativeapp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import net.streamdek.mobile.R

internal data class AudioEnhancerPreset(
  val name: String,
  val voiceDb: Float,
  val bassDb: Float,
  val loudnessMb: Int,
)

private val audioEnhancerPresets = listOf(
  AudioEnhancerPreset("Clear Dialogue", voiceDb = 5.0f, bassDb = 0.0f, loudnessMb = 350),
  AudioEnhancerPreset("Bass Boost", voiceDb = 1.0f, bassDb = 6.0f, loudnessMb = 300),
  AudioEnhancerPreset("Night Mode", voiceDb = 6.0f, bassDb = -2.0f, loudnessMb = 600),
  AudioEnhancerPreset("Balanced", voiceDb = 2.0f, bassDb = 2.0f, loudnessMb = 200),
)

/**
 * UI controls for the existing audio enhancer backend (`dialogueEnhancerEnabled`,
 * `audioEnhancerProfile`, `audioEnhancerVoiceDb`, `audioEnhancerBassDb`,
 * `audioEnhancerLoudnessMb`) which previously had no controls in Settings > Audio.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AudioEnhancerSettingsSection(
  enabled: Boolean,
  profile: String,
  voiceDb: Float,
  bassDb: Float,
  loudnessMb: Int,
  onEnabledChange: (Boolean) -> Unit,
  onProfileChange: (String) -> Unit,
  onVoiceDbChange: (Float) -> Unit,
  onBassDbChange: (Float) -> Unit,
  onLoudnessMbChange: (Int) -> Unit,
) {
  SettingsSection("Audio Enhancer") {
    SettingsSwitchRow(
      icon = "EQ",
      iconColor = Color(0xFF8B5CF6),
      title = "Audio Enhancer",
      subtitle = "Boost speech clarity, bass, and quiet dialogue across playback.",
      checked = enabled,
      onCheckedChange = onEnabledChange,
    )
    if (enabled) {
      SettingsDivider()
      FlowRow(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        audioEnhancerPresets.forEach { preset ->
          FilterChip(
            selected = profile.equals(preset.name, ignoreCase = true),
            onClick = {
              onProfileChange(preset.name)
              onVoiceDbChange(preset.voiceDb)
              onBassDbChange(preset.bassDb)
              onLoudnessMbChange(preset.loudnessMb)
            },
            label = { Text(preset.name, maxLines = 1) },
          )
        }
      }
      EnhancerSliderRow(
        label = "Voice Clarity",
        valueText = "${signedIntLabel(voiceDb.roundToInt())} dB",
        value = voiceDb,
        valueRange = 0f..12f,
        onValueChange = {
          onVoiceDbChange(it)
          onProfileChange("Custom")
        },
      )
      EnhancerSliderRow(
        label = "Bass Boost",
        valueText = "${signedIntLabel(bassDb.roundToInt())} dB",
        value = bassDb,
        valueRange = -4f..12f,
        onValueChange = {
          onBassDbChange(it)
          onProfileChange("Custom")
        },
      )
      EnhancerSliderRow(
        label = "Loudness Gain",
        valueText = "+$loudnessMb mB",
        value = loudnessMb.toFloat(),
        valueRange = 0f..1000f,
        onValueChange = {
          onLoudnessMbChange(it.roundToInt())
          onProfileChange("Custom")
        },
      )
    }
  }
}

@Composable
private fun EnhancerSliderRow(
  label: String,
  valueText: String,
  value: Float,
  valueRange: ClosedFloatingPointRange<Float>,
  onValueChange: (Float) -> Unit,
) {
  Column(modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      Text(
        label,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.weight(1f),
      )
      Text(
        valueText,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
      )
    }
    Slider(
      value = value.coerceIn(valueRange.start, valueRange.endInclusive),
      onValueChange = onValueChange,
      valueRange = valueRange,
      modifier = Modifier.fillMaxWidth(),
    )
  }
}

private fun signedIntLabel(v: Int): String = if (v > 0) "+$v" else "$v"
