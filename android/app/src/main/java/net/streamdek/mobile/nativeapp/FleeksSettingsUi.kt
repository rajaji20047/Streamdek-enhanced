package net.streamdek.mobile.nativeapp

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import net.streamdek.mobile.R

internal fun LazyListScope.fleeksSettingsPage(
  fleeksEnabled: Boolean,
  fleeksHideNavigation: Boolean,
  fleeksNavigationPosition: String,
  onFleeksEnabledChange: (Boolean) -> Unit,
  onFleeksHideNavigationChange: (Boolean) -> Unit,
  onFleeksNavigationPositionChange: (String) -> Unit,
  onOpenFleeks: () -> Unit,
) {
  item {
    val context = LocalContext.current
    val prefs = remember(context) { FleeksPrefs(context) }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
      SettingsSection(stringResource(R.string.fleeks_settings_section)) {
        SettingsSwitchRow(
          icon = "FLK",
          iconColor = Color(0xFFF59E0B),
          title = stringResource(R.string.fleeks_settings_title),
          subtitle = stringResource(R.string.fleeks_settings_switch_subtitle),
          checked = fleeksEnabled,
          onCheckedChange = onFleeksEnabledChange,
        )
        if (fleeksEnabled) {
          SettingsDivider()
          Button(
            onClick = onOpenFleeks,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            shape = StreamDekRadius.thumbShape,
          ) {
            Text(stringResource(R.string.fleeks_back_to_fleeks), fontWeight = FontWeight.Bold)
          }
        }
      }

      SettingsSection(stringResource(R.string.fleeks_section_trailers)) {
        SettingsSwitchRow(
          icon = "PLY",
          iconColor = Color(0xFF22C55E),
          title = stringResource(R.string.fleeks_autoplay),
          subtitle = stringResource(R.string.fleeks_autoplay_description),
          checked = prefs.autoplay,
          onCheckedChange = prefs::updateAutoplay,
        )
        SettingsDivider()
        SettingsSwitchRow(
          icon = "MUT",
          iconColor = Color(0xFF60A5FA),
          title = stringResource(R.string.fleeks_start_muted),
          subtitle = stringResource(R.string.fleeks_start_muted_description),
          checked = prefs.startMuted,
          onCheckedChange = prefs::updateStartMuted,
        )
        SettingsDivider()
        SettingsSwitchRow(
          icon = "WFI",
          iconColor = Color(0xFF06B6D4),
          title = stringResource(R.string.fleeks_wifi_only),
          subtitle = stringResource(R.string.fleeks_wifi_only_description),
          checked = prefs.wifiOnly,
          onCheckedChange = prefs::updateWifiOnly,
        )
        SettingsDivider()
        SettingsSwitchRow(
          icon = "PST",
          iconColor = Color(0xFFA78BFA),
          title = stringResource(R.string.fleeks_poster_mode),
          subtitle = stringResource(R.string.fleeks_poster_mode_description),
          checked = prefs.posterMode,
          onCheckedChange = prefs::updatePosterMode,
        )
        SettingsDivider()
        val fitLabels = mapOf(
          FleeksVideoFit.Fill.key to stringResource(R.string.fleeks_fit_fill),
          FleeksVideoFit.Whole.key to stringResource(R.string.fleeks_fit_whole),
          FleeksVideoFit.Cinematic.key to stringResource(R.string.fleeks_fit_cinematic),
        )
        SettingsChoiceRow(
          icon = "FIT",
          iconColor = Color(0xFFEC4899),
          title = stringResource(R.string.fleeks_framing),
          subtitle = fitLabels[prefs.videoFit.key] ?: prefs.videoFit.key,
          options = FleeksVideoFit.entries.map { it.key },
          selected = prefs.videoFit.key,
          optionLabel = { key -> fitLabels[key] ?: key },
          onSelected = { prefs.updateVideoFit(FleeksVideoFit.fromKey(it)) },
        )
      }

      SettingsSection(stringResource(R.string.fleeks_section_layout)) {
        SettingsSwitchRow(
          icon = "SHK",
          iconColor = Color(0xFF94A3B8),
          title = stringResource(R.string.fleeks_auto_condense),
          subtitle = stringResource(R.string.fleeks_auto_condense_description),
          checked = prefs.autoCondense,
          onCheckedChange = prefs::updateAutoCondense,
        )
        SettingsDivider()
        SettingsSwitchRow(
          icon = "NAV",
          iconColor = Color(0xFFF97316),
          title = stringResource(R.string.fleeks_hide_nav),
          subtitle = stringResource(R.string.fleeks_hide_nav_description),
          checked = fleeksHideNavigation,
          onCheckedChange = onFleeksHideNavigationChange,
        )
        SettingsDivider()
        val navLabels = mapOf(
          "bottom" to stringResource(R.string.fleeks_home),
          "top" to stringResource(R.string.fleeks_navigation_top),
          "side" to stringResource(R.string.fleeks_navigation_side),
        )
        val navOptions = listOf("bottom", "top", "side")
        SettingsChoiceRow(
          icon = "POS",
          iconColor = Color(0xFF38BDF8),
          title = stringResource(R.string.fleeks_navigation_position),
          subtitle = stringResource(R.string.fleeks_navigation_position_description),
          options = navOptions,
          selected = fleeksNavigationPosition.takeIf { it in navOptions } ?: "bottom",
          optionLabel = { key -> navLabels[key] ?: key },
          onSelected = onFleeksNavigationPositionChange,
        )
      }

      SettingsSection(stringResource(R.string.fleeks_section_discovery)) {
        FleeksSettingsActionRow(
          title = stringResource(R.string.fleeks_clear_hidden),
          countLabel = stringResource(R.string.fleeks_hidden_count, prefs.hiddenIds.size),
          enabled = prefs.hiddenIds.isNotEmpty(),
          onClick = prefs::clearHidden,
        )
        SettingsDivider()
        FleeksSettingsActionRow(
          title = stringResource(R.string.fleeks_clear_recent),
          countLabel = stringResource(R.string.fleeks_recent_count, prefs.recentCount),
          enabled = prefs.recentCount > 0,
          onClick = prefs::clearRecent,
        )
      }
    }
  }
}

@Composable
private fun FleeksSettingsActionRow(
  title: String,
  countLabel: String,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
      Text(countLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f))
    }
    TextButton(onClick = onClick, enabled = enabled) {
      Text(stringResource(R.string.action_clear))
    }
  }
}
