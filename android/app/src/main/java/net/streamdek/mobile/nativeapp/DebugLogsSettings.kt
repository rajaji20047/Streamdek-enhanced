package net.streamdek.mobile.nativeapp

import net.streamdek.mobile.R

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/**
 * Settings > Debug Logs — the in-app debug log viewer, modelled on the Infuse debug-logs screen.
 *
 * The buffer is [InAppLogger.entries]: in-memory only, newest 3000 lines kept. Filters are
 * in-memory too. Copy takes the filtered lines (last 500, full text); Clear empties the buffer.
 * Display shows at most 500 lines, each truncated to 300 characters.
 */
@Composable
internal fun DebugLogsSettings() {
  androidx.compose.runtime.LaunchedEffect(Unit) { InAppLogger.publishSnapshot() }
  val entries by InAppLogger.entries.collectAsState()
  var selectedCategory by rememberSaveable { mutableStateOf("__all__") }
  var selectedLevel by rememberSaveable { mutableStateOf("__all__") }
  val clipboard = LocalClipboardManager.current

  val categories = remember(entries) {
    listOf("__all__") + entries.map { it.category }.distinct().sorted()
  }
  val levels = remember { listOf("__all__") + InAppLogger.Level.entries.map { it.label } }
  val filtered = remember(entries, selectedCategory, selectedLevel) {
    entries.filter { entry ->
      (selectedCategory == "__all__" || entry.category == selectedCategory) &&
        (selectedLevel == "__all__" || entry.level.label == selectedLevel)
    }
  }
  val displayed = filtered.takeLast(MAX_DISPLAYED_LOG_LINES)

  val context = LocalContext.current
  var crashReport by remember { mutableStateOf(CrashReports.read(context)) }
  var previousTail by remember { mutableStateOf(InAppLogger.previousSessionTail()) }

  Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
    SettingsSection("Crash report") {
      val report = crashReport
      if (report == null) {
        Text(
          "No crash recorded on this device. If the app ever crashes, the report stays here for you to share — nothing is uploaded automatically.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
        )
      } else {
        Text(
          report.lineSequence().take(4).joinToString("\n"),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          TextButton(onClick = {
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
              type = "text/plain"
              putExtra(android.content.Intent.EXTRA_SUBJECT, "StreamDek crash report")
              putExtra(android.content.Intent.EXTRA_TEXT, report)
            }
            runCatching {
              context.startActivity(
                android.content.Intent.createChooser(send, "Share crash report")
                  .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
              )
            }
          }) { Text("Share crash report") }
          TextButton(onClick = {
            clipboard.setText(AnnotatedString(report))
          }) { Text(stringResource(R.string.action_copy)) }
          TextButton(onClick = {
            CrashReports.clear(context)
            crashReport = null
          }) { Text(stringResource(R.string.debug_logs_clear)) }
        }
      }
    }
    val tail = previousTail
    if (tail != null) {
      SettingsSection("Previous session log") {
        Text(
          tail.lineSequence().toList().takeLast(4).joinToString("\n"),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          TextButton(onClick = {
            clipboard.setText(AnnotatedString(tail))
          }) { Text(stringResource(R.string.action_copy)) }
          TextButton(onClick = {
            InAppLogger.clearPreviousSessionTail()
            previousTail = null
          }) { Text(stringResource(R.string.debug_logs_clear)) }
        }
      }
    }
    SettingsSection(stringResource(R.string.debug_logs_category)) {
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        categories.forEach { category ->
          FilterChip(
            selected = selectedCategory == category,
            onClick = { selectedCategory = category },
            label = { Text(if (category == "__all__") stringResource(R.string.debug_logs_all) else category) },
          )
        }
      }
    }
    SettingsSection(stringResource(R.string.debug_logs_level)) {
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        levels.forEach { level ->
          FilterChip(
            selected = selectedLevel == level,
            onClick = { selectedLevel = level },
            label = { Text(if (level == "__all__") stringResource(R.string.debug_logs_all) else level) },
          )
        }
      }
    }
    SettingsSection(stringResource(R.string.settings_m_debug_logs)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            stringResource(R.string.debug_logs_copy, filtered.size),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            stringResource(R.string.debug_logs_copy_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
          )
        }
        TextButton(onClick = {
          clipboard.setText(AnnotatedString(filtered.takeLast(MAX_DISPLAYED_LOG_LINES).joinToString("\n") { it.line }))
        }) {
          Text(stringResource(R.string.action_copy))
        }
      }
      SettingsDivider()
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            stringResource(R.string.debug_logs_clear),
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            stringResource(R.string.debug_logs_clear_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
          )
        }
        TextButton(onClick = { InAppLogger.clear() }) {
          Text(stringResource(R.string.action_clear))
        }
      }
    }
    SettingsSection(stringResource(R.string.settings_m_debug_logs)) {
      if (entries.isEmpty()) {
        Text(
          stringResource(R.string.debug_logs_empty),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
          modifier = Modifier.padding(vertical = 8.dp),
        )
      } else if (displayed.isEmpty()) {
        Text(
          stringResource(R.string.debug_logs_no_match),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
          modifier = Modifier.padding(vertical = 8.dp),
        )
      } else {
        Box(
          modifier = Modifier.fillMaxWidth().height(360.dp)
            .verticalScroll(rememberScrollState())
            .horizontalScroll(rememberScrollState()),
        ) {
          SelectionContainer {
            Text(
              displayed.joinToString("\n") { it.line.take(MAX_DISPLAYED_LINE_CHARS) },
              style = MaterialTheme.typography.bodySmall,
              fontFamily = FontFamily.Monospace,
              color = MaterialTheme.colorScheme.onSurface,
            )
          }
        }
      }
    }
    Text(
      stringResource(
        R.string.debug_logs_showing,
        displayed.size,
        filtered.size,
        entries.size,
        InAppLogger.maxRetainedEntries,
      ),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
    )
    Text(
      stringResource(R.string.debug_logs_memory_only),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
    )
  }
}

private const val MAX_DISPLAYED_LOG_LINES = 500
private const val MAX_DISPLAYED_LINE_CHARS = 300
