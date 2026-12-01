@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package net.streamdek.mobile.nativeapp

import android.util.Log
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.streamdek.mobile.R

/**
 * Hosts the download-export flow for one downloads list (official's `rememberDownloadExport`,
 * `h90.t()`): returns the `(DownloadEntry) -> Unit` the list hands to its actions dialog.
 *
 * The export runs first into a temp file in the cache dir, then the system save picker
 * ([ActivityResultContracts.CreateDocument]) asks where it goes; on pick, the temp file is
 * copied to that URI, on cancel it is deleted. The working dialog shows while either step
 * runs. The picker's mime type is fixed when the contract is registered, so it is the wildcard mime type
 * and the suggested filename — title plus the sniffed container extension — is what tells
 * the picker and the receiving app the real format.
 */
@Composable
internal fun rememberDownloadExport(): (DownloadEntry) -> Unit {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  var progress by remember { mutableStateOf<Int?>(null) }
  var pending by remember { mutableStateOf<ExportedDownload?>(null) }

  fun fail(error: Throwable?) {
    progress = null
    val reason = (error as? ExportFailedException)?.reason
    if (error != null) Log.w("DownloadExport", "Export failed: ${error.javaClass.simpleName}")
    Toast.makeText(context, reason ?: R.string.download_export_failed, Toast.LENGTH_LONG).show()
  }

  val createLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
    val exported = pending
    pending = null
    if (exported == null) return@rememberLauncherForActivityResult
    if (uri == null) {
      // Picker cancelled: the temp file is ours to drop.
      exported.file.delete()
      return@rememberLauncherForActivityResult
    }
    scope.launch {
      progress = 0
      try {
        StreamDekDownloads.copyToUri(exported.file, uri) { value -> progress = value }
        progress = null
        Toast.makeText(context, R.string.download_export_complete, Toast.LENGTH_SHORT).show()
      } catch (error: Throwable) {
        fail(error)
      }
    }
  }

  val export: (DownloadEntry) -> Unit = { entry ->
    scope.launch {
      progress = 0
      val download = StreamDekDownloads.getDownload(entry.id)
      if (download == null) {
        fail(ExportFailedException(R.string.download_export_missing))
        return@launch
      }
      val exported = try {
        StreamDekDownloads.exportToTempFile(download) { value -> progress = value }
      } catch (error: Throwable) {
        fail(error)
        return@launch
      }
      pending = exported
      createLauncher.launch(downloadExportFileName(entry.title, exported.format.extension))
      progress = null
    }
  }

  if (progress != null) {
    DownloadExportWorkingDialog(progress ?: 0)
  }
  return export
}

/** The export row in the download actions dialog (official's `h90.j`): always rendered, its
 * capability deciding whether it can be tapped and what the line underneath says. */
@Composable
internal fun DownloadExportAction(
  download: DownloadEntry,
  onExport: (DownloadEntry) -> Unit,
) {
  var capability by remember(download.id, download.state) { mutableStateOf<DownloadExportCapability?>(null) }
  LaunchedEffect(download.id, download.state) {
    capability = withContext(Dispatchers.IO) {
      runCatching {
        StreamDekDownloads.getDownload(download.id)?.let { StreamDekDownloads.exportCapability(it) }
      }.getOrNull()
    }
  }
  val reason = capability?.reason
  AmbientActionRow(
    label = stringResource(R.string.action_export_download),
    secondaryLabel = if (reason != null) {
      stringResource(reason)
    } else if (capability == null) {
      stringResource(R.string.download_export_checking)
    } else {
      null
    },
    icon = Icons.Rounded.Share,
    enabled = capability?.format != null,
  ) { onExport(download) }
}

/** The "preparing and saving" dialog: the working text, a spinner and the percent so far. */
@Composable
private fun DownloadExportWorkingDialog(progress: Int) {
  AlertDialog(
    onDismissRequest = {},
    properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    confirmButton = {},
    text = {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
        Text(
          stringResource(R.string.download_export_working),
          modifier = Modifier.weight(1f),
          style = MaterialTheme.typography.bodyMedium,
        )
        Text(
          NumberFormat.getPercentInstance().format(progress / 100.0),
          style = MaterialTheme.typography.bodyMedium,
        )
      }
    },
  )
}
