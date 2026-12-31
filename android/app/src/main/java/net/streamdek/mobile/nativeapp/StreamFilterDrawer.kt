package net.streamdek.mobile.nativeapp

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import net.streamdek.mobile.R

/**
 * In-place quick stream filter bottom sheet reachable right from the Title Detail Sources tab,
 * so viewers can tweak resolution/format/HDR limits without navigating away to Settings.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun StreamFilterDrawer(
  filters: StreamFilterSettings,
  onFiltersChange: (StreamFilterSettings) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val resolutions = listOf(2160, 1440, 1080, 720, 480)
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp)
        .padding(bottom = 28.dp),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(Icons.Rounded.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text(
          stringResource(R.string.stream_filter_title),
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.Black,
          modifier = Modifier.weight(1f),
        )
        Switch(
          checked = filters.enabled,
          onCheckedChange = { onFiltersChange(filters.copy(enabled = it)) },
        )
      }

      Text(
        "Resolutions",
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        resolutions.forEach { res ->
          val selected = res in filters.allowedResolutions
          FilterChip(
            selected = selected,
            onClick = {
              val next = if (selected) {
                (filters.allowedResolutions - res).ifEmpty { filters.allowedResolutions }
              } else {
                filters.allowedResolutions + res
              }
              onFiltersChange(filters.copy(allowedResolutions = next))
            },
            label = { Text("${res}p") },
          )
        }
      }

      Text(
        "Video formats",
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        VIDEO_FORMATS.forEach { format ->
          val selected = format in filters.allowedVideoFormats
          FilterChip(
            selected = selected,
            onClick = {
              val next = if (selected) filters.allowedVideoFormats - format else filters.allowedVideoFormats + format
              onFiltersChange(filters.copy(allowedVideoFormats = next))
            },
            label = { Text(formatDisplayLabel(format)) },
          )
        }
      }

      Text(
        "Audio formats",
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
      )
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        AUDIO_FORMATS.forEach { format ->
          val selected = format in filters.allowedAudioFormats
          FilterChip(
            selected = selected,
            onClick = {
              val next = if (selected) filters.allowedAudioFormats - format else filters.allowedAudioFormats + format
              onFiltersChange(filters.copy(allowedAudioFormats = next))
            },
            label = { Text(formatDisplayLabel(format)) },
          )
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        OutlinedButton(
          onClick = { onFiltersChange(StreamFilterSettings.DEFAULT) },
          modifier = Modifier.weight(1f).heightIn(min = 46.dp),
          shape = StreamDekRadius.pill,
          contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        ) {
          Text(stringResource(R.string.player_delay_reset), fontWeight = FontWeight.SemiBold)
        }
        Button(
          onClick = onDismiss,
          modifier = Modifier.weight(1f).heightIn(min = 46.dp),
          shape = StreamDekRadius.pill,
          contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        ) {
          Text(stringResource(R.string.action_done), fontWeight = FontWeight.Bold)
        }
      }
      Spacer(Modifier.height(4.dp))
    }
  }
}

@Composable
internal fun StreamFilterButton(
  active: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val accent = MaterialTheme.colorScheme.primary
  val foreground = MaterialTheme.colorScheme.onSurface
  OutlinedButton(
    onClick = onClick,
    modifier = modifier.heightIn(min = 38.dp),
    shape = StreamDekRadius.pill,
    border = BorderStroke(
      width = 1.dp,
      color = if (active) accent.copy(alpha = 0.45f) else foreground.copy(alpha = 0.16f),
    ),
    colors = ButtonDefaults.outlinedButtonColors(
      containerColor = if (active) accent.copy(alpha = 0.14f) else foreground.copy(alpha = 0.06f),
      contentColor = if (active) accent else foreground.copy(alpha = 0.86f),
    ),
    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
  ) {
    Icon(
      Icons.Rounded.Tune,
      contentDescription = stringResource(R.string.stream_filter_title),
      modifier = Modifier.size(16.dp),
    )
    Spacer(Modifier.width(7.dp))
    Text(
      "Filter",
      style = MaterialTheme.typography.labelLarge,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
    )
  }
}

private fun formatDisplayLabel(key: String): String = when (key) {
  "hevc" -> "HEVC"
  "av1" -> "AV1"
  "dolbyVision" -> "Dolby Vision"
  "dv5" -> "DV Profile 5"
  "dv7" -> "DV Profile 7"
  "hdr" -> "HDR"
  "remux" -> "Remux"
  "threeD" -> "3D"
  "aiUpscale" -> "AI Upscale"
  "atmos" -> "Atmos"
  "truehd" -> "TrueHD"
  "dts" -> "DTS"
  "dtshd" -> "DTS-HD"
  else -> key
}
