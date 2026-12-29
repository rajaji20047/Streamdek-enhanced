package net.streamdek.mobile.nativeapp

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.streamdek.mobile.R
import net.streamdek.mobile.debrid.DebridCloudItem
import net.streamdek.mobile.debrid.DebridManager
import net.streamdek.mobile.debrid.DebridTorrentStatus

/** The four services Cloud Manager can browse, in the official order. */
private val CloudBrowseProviders = listOf("real-debrid", "torbox", "alldebrid", "premiumize")

private enum class CloudSort { Recent, Name, Largest }

private fun cloudProviderLabel(provider: String): String = when (provider) {
  "real-debrid" -> "Real-Debrid"
  "torbox" -> "TorBox"
  "alldebrid" -> "AllDebrid"
  "premiumize" -> "Premiumize"
  else -> provider
}

private fun cloudSizeLabel(bytes: Long): String {
  if (bytes <= 0) return ""
  val gb = bytes / 1_000_000_000.0
  return if (gb >= 1.0) String.format(java.util.Locale.US, "%.2f GB", gb)
  else String.format(java.util.Locale.US, "%.0f MB", bytes / 1_000_000.0)
}

private fun isCloudVideo(name: String): Boolean {
  val lower = name.lowercase()
  return listOf(".mkv", ".mp4", ".avi", ".mov", ".webm", ".m4v", ".ts", ".wmv", ".mpg", ".mpeg")
    .any { lower.endsWith(it) }
}

/**
 * Cloud Manager: browse, play and download what a connected premium service already holds.
 *
 * Talks to the service from this device with the stored key, cloud-only services included —
 * that toggle keeps a service out of source checks, not out of its own cloud. A service whose
 * key lives only in the StreamDek account (server-side mode, nothing stored here) cannot be
 * browsed from the phone and says so instead of failing silently.
 */
@Composable
internal fun CloudManagerSettings(
  accounts: List<DebridAccount>,
  onPlayCloudFile: (providerLabel: String, filename: String, url: String, sizeBytes: Long) -> Unit,
  onDownloadCloudFile: (providerLabel: String, filename: String, url: String, sizeBytes: Long) -> Unit,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val connected = accounts.filter { it.provider in CloudBrowseProviders }.sortedBy { it.priority }
  var provider by rememberSaveable(connected.map { it.provider }) {
    mutableStateOf(connected.firstOrNull()?.provider.orEmpty())
  }
  var folderStack by rememberSaveable(provider) { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
  var items by remember(provider, folderStack) { mutableStateOf<List<DebridCloudItem>>(emptyList()) }
  var loading by remember(provider, folderStack) { mutableStateOf(false) }
  var error by remember(provider, folderStack) { mutableStateOf<String?>(null) }
  var query by rememberSaveable(provider) { mutableStateOf("") }
  var sort by rememberSaveable { mutableStateOf(CloudSort.Recent) }
  var refreshKey by remember { mutableIntStateOf(0) }
  var resolvingId by remember { mutableStateOf<String?>(null) }

  val folderId = folderStack.lastOrNull()?.first

  LaunchedEffect(provider, folderStack, refreshKey) {
    if (provider.isBlank()) return@LaunchedEffect
    loading = true
    error = null
    val client = DebridManager.cloudClient(context, provider)
    if (client == null || !client.supportsCloudBrowse) {
      items = emptyList()
      error = if (client == null) {
        "This service's key is not on this device. Turn off account key sync in Premium Services, or reconnect it here."
      } else {
        null
      }
      loading = false
      return@LaunchedEffect
    }
    runCatching { client.listCloud(folderId) }
      .onSuccess { items = it }
      .onFailure { failure ->
        items = emptyList()
        error = failure.message?.takeIf { it.isNotBlank() }
      }
    loading = false
  }

  fun resolveAnd(item: DebridCloudItem, download: Boolean) {
    if (resolvingId != null) return
    resolvingId = item.id
    scope.launch {
      val client = DebridManager.cloudClient(context, provider)
      val link = client?.let { runCatching { it.resolveCloudItem(item, folderId) }.getOrNull() }
      resolvingId = null
      if (link == null || link.url.isBlank()) {
        error = "The service gave a link that can't be played here."
        return@launch
      }
      val label = cloudProviderLabel(provider)
      val name = link.filename.ifBlank { item.name }
      if (download) onDownloadCloudFile(label, name, link.url, link.filesize)
      else onPlayCloudFile(label, name, link.url, link.filesize)
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
    if (connected.isEmpty()) {
      SettingsSection(stringResource(R.string.settings_cloud_manager)) {
        Text(
          stringResource(R.string.cloud_none_title),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          stringResource(R.string.cloud_none_detail),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
        )
      }
      return@Column
    }

    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      items(connected, key = { it.provider }) { account ->
        FilterChip(
          selected = account.provider == provider,
          onClick = { provider = account.provider; folderStack = emptyList() },
          label = {
            Text(
              if (account.cloudOnly) {
                cloudProviderLabel(account.provider) + " · Cloud Manager only"
              } else {
                cloudProviderLabel(account.provider)
              },
            )
          },
        )
      }
    }

    OutlinedTextField(
      value = query,
      onValueChange = { query = it },
      modifier = Modifier.fillMaxWidth(),
      singleLine = true,
      leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
      placeholder = { Text(stringResource(R.string.cloud_search_hint)) },
    )

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (folderStack.isNotEmpty()) {
        OutlinedButton(onClick = { folderStack = folderStack.dropLast(1) }, shape = StreamDekRadius.pill) {
          Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, modifier = Modifier.size(17.dp))
          Spacer(Modifier.width(6.dp))
          Text(folderStack.last().second, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
      }
      Spacer(Modifier.weight(1f))
      FilterChip(selected = sort == CloudSort.Recent, onClick = { sort = CloudSort.Recent }, label = { Text(stringResource(R.string.cloud_sort_recent)) })
      FilterChip(selected = sort == CloudSort.Name, onClick = { sort = CloudSort.Name }, label = { Text(stringResource(R.string.cloud_sort_name)) })
      FilterChip(selected = sort == CloudSort.Largest, onClick = { sort = CloudSort.Largest }, label = { Text(stringResource(R.string.cloud_sort_largest)) })
      IconButton(onClick = { refreshKey++ }) {
        Icon(Icons.Rounded.Refresh, contentDescription = stringResource(R.string.cloud_action_refresh))
      }
    }

    val visible = items
      .filter { query.isBlank() || it.name.contains(query.trim(), ignoreCase = true) }
      .let { filtered ->
        when (sort) {
          CloudSort.Recent -> filtered.sortedWith(
            compareByDescending<DebridCloudItem> { it.status != DebridTorrentStatus.Cached }
              .thenByDescending { it.addedAtMs },
          )
          CloudSort.Name -> filtered.sortedBy { it.name.lowercase() }
          CloudSort.Largest -> filtered.sortedByDescending { it.size }
        }
      }
    val arriving = items.count { it.status == DebridTorrentStatus.Downloading || it.status == DebridTorrentStatus.Queued }
    val storedBytes = items.filter { it.status == DebridTorrentStatus.Cached }.sumOf { it.size }

    SettingsSection(cloudProviderLabel(provider)) {
      if (folderStack.isEmpty() && items.isNotEmpty()) {
        Text(
          stringResource(R.string.cloud_stat_storage) + " · " + cloudSizeLabel(storedBytes) +
            if (arriving > 0) "  ·  " + stringResource(R.string.cloud_stat_arriving) + " $arriving" else "",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
        )
        SettingsDivider()
      }
      when {
        loading -> Box(modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp), contentAlignment = Alignment.Center) {
          CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
        }
        error != null -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(
            stringResource(R.string.cloud_failed_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            error.orEmpty(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
          )
          Button(onClick = { refreshKey++ }, shape = StreamDekRadius.pill) {
            Text(stringResource(R.string.cloud_action_retry))
          }
        }
        visible.isEmpty() -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            stringResource(if (query.isBlank()) R.string.cloud_empty_title else R.string.cloud_no_match_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            if (query.isBlank()) {
              stringResource(R.string.cloud_empty_detail, cloudProviderLabel(provider))
            } else {
              stringResource(R.string.cloud_no_match_detail)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
          )
        }
        else -> visible.forEachIndexed { index, item ->
          if (index > 0) SettingsDivider()
          CloudItemRow(
            item = item,
            resolving = resolvingId == item.id,
            onOpen = {
              if (item.isFolder) folderStack = folderStack + (item.id to item.name)
              else if (item.status == DebridTorrentStatus.Cached) resolveAnd(item, download = false)
            },
            onPlay = { resolveAnd(item, download = false) },
            onDownload = { resolveAnd(item, download = true) },
          )
        }
      }
    }
  }
}

@Composable
private fun CloudItemRow(
  item: DebridCloudItem,
  resolving: Boolean,
  onOpen: () -> Unit,
  onPlay: () -> Unit,
  onDownload: () -> Unit,
) {
  val playable = !item.isFolder && item.status == DebridTorrentStatus.Cached && isCloudVideo(item.name)
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable(enabled = item.isFolder || playable) { onOpen() }
      .padding(vertical = 10.dp),
    horizontalArrangement = Arrangement.spacedBy(12.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      if (item.isFolder) Icons.Rounded.Folder else Icons.Rounded.Movie,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.primary,
      modifier = Modifier.size(24.dp),
    )
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        item.name,
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
      val statusLine = when (item.status) {
        DebridTorrentStatus.Downloading -> stringResource(R.string.cloud_status_downloading, item.progress.coerceIn(0, 100))
        DebridTorrentStatus.Queued -> stringResource(R.string.cloud_status_queued)
        DebridTorrentStatus.Error -> stringResource(R.string.cloud_status_error)
        DebridTorrentStatus.Cached -> cloudSizeLabel(item.size)
      }
      if (statusLine.isNotBlank()) {
        Text(
          statusLine,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
        )
      }
    }
    if (resolving) {
      CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
    } else if (playable) {
      IconButton(onClick = onPlay) {
        Icon(Icons.Rounded.PlayArrow, contentDescription = stringResource(R.string.cloud_action_play))
      }
      IconButton(onClick = onDownload) {
        Icon(Icons.Rounded.Download, contentDescription = stringResource(R.string.cloud_action_download))
      }
    }
  }
}
