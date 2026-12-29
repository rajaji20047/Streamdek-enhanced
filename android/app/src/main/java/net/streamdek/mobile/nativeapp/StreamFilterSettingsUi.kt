package net.streamdek.mobile.nativeapp

import net.streamdek.mobile.R

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/**
 * Settings › Stream filtering: the limits that decide which sources are eligible, and what
 * Auto prefers among them. Every change saves and syncs as one encoded setting.
 */
@Composable
internal fun StreamFilterSettingsPage(
  filters: StreamFilterSettings,
  onFiltersChange: (StreamFilterSettings) -> Unit,
  preferredQuality: String,
  onPreferredQualityChange: (String) -> Unit,
  maxFileSizeGb: Int,
  onMaxFileSizeChange: (Int) -> Unit,
  skipShortSources: Boolean,
  onSkipShortSourcesChange: (Boolean) -> Unit,
) {
  // Resolved here because optionLabel is an ordinary lambda and cannot read resources.
  val noLimitLabel = stringResource(R.string.stream_filter_no_limit)
  Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
    SettingsSection(stringResource(R.string.stream_filter_title)) {
      SettingsSwitchRow(
        "FLT", Color(0xFF22C55E),
        stringResource(R.string.stream_filter_enable),
        stringResource(R.string.stream_filter_settings_description),
        filters.enabled,
      onCheckedChange = { onFiltersChange(filters.copy(enabled = it)) },
      )
    }

    SettingsSection(stringResource(R.string.stream_filter_limits)) {
      SettingsChoiceRow(
        "MB", Color(0xFFF97316),
        stringResource(R.string.stream_filter_max_bitrate),
        stringResource(R.string.stream_filter_max_bitrate_description),
        listOf("0", "5", "10", "15", "20", "30", "50"),
        filters.maxBitrateMbps.toString(),
        optionLabel = { option ->
          if (option == "0") noLimitLabel else "$option Mbps"
        },
      ) { onFiltersChange(filters.copy(maxBitrateMbps = it.toIntOrNull() ?: 0)) }
      SettingsDivider()
      SettingsSwitchRow(
        "UNK", Color(0xFF94A3B8),
        stringResource(R.string.stream_filter_hide_unknown),
        stringResource(R.string.stream_filter_hide_unknown_description),
        filters.hideUnknownBitrate,
      onCheckedChange = { onFiltersChange(filters.copy(hideUnknownBitrate = it)) },
      )
      SettingsDivider()
      SettingsChoiceRow(
        "GB", Color(0xFFF97316),
        stringResource(R.string.settings_row_max_file_size),
        stringResource(R.string.settings_m_exclude_streams_larger_than_this_size),
        listOf("0", "4", "8", "12", "20"),
        maxFileSizeGb.toString(),
        choice = SettingsChoice.MaxFileSize,
      ) { onMaxFileSizeChange(it.toInt()) }
    }

    SettingsSection(stringResource(R.string.stream_filter_resolution)) {
      FILTER_RESOLUTIONS.forEachIndexed { index, resolution ->
        if (index > 0) SettingsDivider()
        val allowed = resolution in filters.allowedResolutions
        SettingsSwitchRow(
          "${resolution / 100}", Color(0xFF38BDF8),
          resolutionLabel(resolution),
          stringResource(R.string.stream_filter_allow_resolution),
          allowed,
        onCheckedChange = { checked ->
          val next = if (checked) {
            filters.allowedResolutions + resolution
          } else {
            // At least one resolution stays allowed, and the preferred quality is protected:
            // turning off the last one, or the preferred one, does nothing.
            val preferred = preferredQuality.removeSuffix("p").toIntOrNull()
            if (filters.allowedResolutions.size <= 1 || resolution == preferred) {
              filters.allowedResolutions
            } else {
              filters.allowedResolutions - resolution
            }
          }
          onFiltersChange(filters.copy(allowedResolutions = next))
        }
        )
      }
    }

    SettingsSection(stringResource(R.string.stream_filter_video)) {
      VIDEO_FORMATS.forEachIndexed { index, format ->
        if (index > 0) SettingsDivider()
        SettingsSwitchRow(
          formatGlyph(format), Color(0xFFA78BFA),
          formatLabel(format),
          stringResource(
            when (format) {
              "dv5", "dv7" -> R.string.stream_filter_dv_profile_description
              else -> R.string.stream_filter_permit_description
            },
          ),
          format in filters.allowedVideoFormats,
        onCheckedChange = { checked ->
          onFiltersChange(
            filters.copy(
              allowedVideoFormats = if (checked) filters.allowedVideoFormats + format else filters.allowedVideoFormats - format,
              // A preference for a format that is no longer allowed cannot stand.
              preferredFormats = if (checked) filters.preferredFormats else filters.preferredFormats - format,
            ),
          )
        }
        )
      }
      if ("remux" !in filters.allowedVideoFormats && "dolbyVision" !in filters.allowedVideoFormats) {
        SettingsDivider()
        Text(
          stringResource(R.string.stream_filter_4k_limited),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
        )
      }
    }

    SettingsSection(stringResource(R.string.stream_filter_audio)) {
      AUDIO_FORMATS.forEachIndexed { index, format ->
        if (index > 0) SettingsDivider()
        SettingsSwitchRow(
          formatGlyph(format), Color(0xFF22D3EE),
          formatLabel(format),
          stringResource(
            if (format == "atmos") R.string.stream_filter_atmos_description
            else R.string.stream_filter_permit_description,
          ),
          format in filters.allowedAudioFormats,
        onCheckedChange = { checked ->
          onFiltersChange(
            filters.copy(
              allowedAudioFormats = if (checked) filters.allowedAudioFormats + format else filters.allowedAudioFormats - format,
              preferredFormats = if (checked) filters.preferredFormats else filters.preferredFormats - format,
            ),
          )
        }
        )
      }
    }

    SettingsSection(stringResource(R.string.stream_filter_preferences)) {
      SettingsChoiceRow(
        "Q", Color(0xFF22C55E),
        stringResource(R.string.settings_row_preferred_quality),
        stringResource(R.string.stream_filter_preferred_quality_description),
        listOf("2160p", "1080p", "720p", "Auto"),
        preferredQuality,
      ) { onPreferredQualityChange(it) }
      (VIDEO_FORMATS + AUDIO_FORMATS).forEach { format ->
        val allowed = format in filters.allowedVideoFormats || format in filters.allowedAudioFormats
        SettingsDivider()
        SettingsSwitchRow(
          formatGlyph(format), Color(0xFFF59E0B),
          stringResource(R.string.stream_filter_prefer_format, formatLabel(format)),
          stringResource(
            if (allowed) R.string.stream_filter_preference_description
            else R.string.stream_filter_preference_blocked,
          ),
          format in filters.preferredFormats,
          enabled = allowed,
        onCheckedChange = { checked ->
          onFiltersChange(
            filters.copy(
              preferredFormats = if (checked) filters.preferredFormats + format else filters.preferredFormats - format,
            ),
          )
        }
        )
      }
    }

    SettingsSection(stringResource(R.string.stream_filter_recovery)) {
      SettingsSwitchRow(
        "SKP", Color(0xFF14B8A6),
        stringResource(R.string.stream_filter_skip_short),
        stringResource(R.string.stream_filter_skip_short_description),
        skipShortSources,
        onSkipShortSourcesChange,
      )
      SettingsDivider()
      SettingsSwitchRow(
        "429", Color(0xFFEF4444),
        stringResource(R.string.stream_filter_rate_switch),
        stringResource(R.string.stream_filter_rate_switch_description),
        filters.switchOnRateLimit,
      onCheckedChange = { onFiltersChange(filters.copy(switchOnRateLimit = it)) },
      )
      SettingsDivider()
      SettingsSwitchRow(
        "TIT", Color(0xFF94A3B8),
        stringResource(R.string.stream_filter_incorrect_title),
        stringResource(R.string.stream_filter_incorrect_title_description),
        filters.allowTitleMismatches,
      onCheckedChange = { onFiltersChange(filters.copy(allowTitleMismatches = it)) },
      )
    }

    SettingsSection(stringResource(R.string.stream_filter_title)) {
      SettingsNavRow(
        "RST", Color(0xFFEF4444),
        stringResource(R.string.stream_filter_reset),
        stringResource(R.string.stream_filter_reset_description),
      ) {
        onFiltersChange(StreamFilterSettings.DEFAULT)
        onPreferredQualityChange("1080p")
        onMaxFileSizeChange(8)
      }
    }
  }
}

@Composable
private fun resolutionLabel(resolution: Int): String = stringResource(
  when (resolution) {
    4320 -> R.string.stream_filter_8k
    2160 -> R.string.stream_filter_uhd
    1440 -> R.string.stream_filter_qhd
    1080 -> R.string.stream_filter_fhd
    720 -> R.string.stream_filter_hd
    576 -> R.string.stream_filter_sd576
    480 -> R.string.stream_filter_sd480
    else -> R.string.stream_filter_sd360
  },
)

@Composable
private fun formatLabel(format: String): String = stringResource(
  when (format) {
    "hevc" -> R.string.stream_filter_hevc
    "av1" -> R.string.stream_filter_av1
    "dolbyVision" -> R.string.stream_filter_dv
    "dv5" -> R.string.stream_filter_dv5
    "dv7" -> R.string.stream_filter_dv7
    "hdr" -> R.string.stream_filter_hdr
    "remux" -> R.string.stream_filter_remux
    "threeD" -> R.string.stream_filter_3d
    "aiUpscale" -> R.string.stream_filter_upscale
    "atmos" -> R.string.stream_filter_atmos
    "truehd" -> R.string.stream_filter_truehd
    "dtshd" -> R.string.stream_filter_dtshd
    else -> R.string.stream_filter_dts
  },
)

private fun formatGlyph(format: String): String = when (format) {
  "hevc" -> "265"
  "av1" -> "AV1"
  "dolbyVision" -> "DV"
  "dv5" -> "DV5"
  "dv7" -> "DV7"
  "hdr" -> "HDR"
  "remux" -> "RMX"
  "threeD" -> "3D"
  "aiUpscale" -> "AI"
  "atmos" -> "ATM"
  "truehd" -> "THD"
  "dtshd" -> "DHD"
  else -> "DTS"
}
