package net.streamdek.mobile.nativeapp

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.streamdek.mobile.R

/**
 * Collections settings: create folders, choose Home visibility, import/export/share.
 * Titles are added from a title page's Collection button; here a folder opens to its titles
 * so one can be removed without hunting the title down again.
 */
internal data class CollectionActions(
  val collections: List<UserCollection>,
  val addItem: (MediaItem, String) -> Unit,
  val createWithItem: (MediaItem, String) -> Unit,
)

internal val LocalCollectionActions =
  androidx.compose.runtime.staticCompositionLocalOf<CollectionActions?> { null }

@Composable
internal fun CollectionsSettings(
  collections: List<UserCollection>,
  stagedImport: String?,
  onStagedImportConsumed: () -> Unit,
  onCreate: (name: String, emoji: String) -> Unit,
  onRename: (id: String, name: String, emoji: String, description: String) -> Unit,
  onDelete: (id: String) -> Unit,
  onSetShowOnHome: (id: String, show: Boolean) -> Unit,
  onRemoveItem: (collectionId: String, item: CollectionItem) -> Unit,
  onImport: (raw: String) -> Int,
  onOpenTitle: (MediaItem) -> Unit,
  onDuplicate: (id: String) -> Unit = {},
  onMove: (id: String, direction: Int) -> Unit = { _, _ -> },
) {
  val context = LocalContext.current
  var creating by rememberSaveable { mutableStateOf(false) }
  var editing by remember { mutableStateOf<UserCollection?>(null) }
  var openId by rememberSaveable { mutableStateOf<String?>(null) }
  var importText by rememberSaveable { mutableStateOf("") }
  var importMessage by rememberSaveable { mutableStateOf<String?>(null) }

  LaunchedEffect(stagedImport) {
    val raw = stagedImport ?: return@LaunchedEffect
    val count = onImport(raw)
    importMessage = if (count > 0) "Imported $count collection(s)." else "That collection link could not be read."
    onStagedImportConsumed()
  }

  Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
    SettingsSection(stringResource(R.string.collections_title)) {
      if (collections.isEmpty()) {
        Text(
          stringResource(R.string.collections_none_title),
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
          stringResource(R.string.collections_none_detail),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
        )
      }
      collections.forEachIndexed { index, collection ->
        if (index > 0) SettingsDivider()
        Row(
          modifier = Modifier.fillMaxWidth().clickable {
            openId = if (openId == collection.id) null else collection.id
          }.padding(vertical = 10.dp),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(Icons.Rounded.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
              collection.displayName,
              style = MaterialTheme.typography.bodyMedium,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              buildString {
                append("${collection.items.size} titles")
                if (collection.description.isNotBlank()) append(" · " + collection.description)
              },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          IconButton(onClick = {
            val link = "https://www.streamdek.net/collection?data=" + CollectionsCodec.shareData(collection)
            val send = Intent(Intent.ACTION_SEND).apply {
              type = "text/plain"
              putExtra(Intent.EXTRA_SUBJECT, collection.displayName)
              putExtra(Intent.EXTRA_TEXT, collection.displayName + "\n" + link)
            }
            runCatching {
              context.startActivity(Intent.createChooser(send, "Share collection").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
          }) {
            Icon(Icons.Rounded.Share, contentDescription = "Share collection")
          }
          IconButton(onClick = { editing = collection }) {
            Text("Edit", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth().padding(start = 36.dp, bottom = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            stringResource(R.string.collections_show_on_home),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Switch(checked = collection.showOnHome, onCheckedChange = { onSetShowOnHome(collection.id, it) })
        }
        Row(
          modifier = Modifier.fillMaxWidth().padding(start = 36.dp, bottom = 8.dp),
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          TextButton(onClick = { onMove(collection.id, -1) }, enabled = index > 0) { Text("Move up") }
          TextButton(onClick = { onMove(collection.id, 1) }, enabled = index < collections.lastIndex) { Text("Move down") }
          TextButton(onClick = { onDuplicate(collection.id) }) { Text("Duplicate") }
          val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
          TextButton(onClick = {
            clipboard.setText(androidx.compose.ui.text.AnnotatedString(CollectionsCodec.encode(listOf(collection))))
            importMessage = "Collection JSON copied."
          }) { Text("Copy JSON") }
        }
        if (openId == collection.id) {
          if (collection.items.isEmpty()) {
            Text(
              "No titles yet. Open a title and use its Collection button.",
              modifier = Modifier.padding(start = 36.dp, bottom = 10.dp),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
            )
          }
          collection.items.forEach { item ->
            Row(
              modifier = Modifier.fillMaxWidth().padding(start = 36.dp, top = 6.dp, bottom = 6.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                item.title.ifBlank { item.id },
                modifier = Modifier.weight(1f).clickable { onOpenTitle(item.toMediaItem()) },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
              IconButton(onClick = { onRemoveItem(collection.id, item) }) {
                Icon(Icons.Rounded.Delete, contentDescription = "Remove from collection", modifier = Modifier.size(19.dp))
              }
            }
          }
        }
      }
      Spacer(Modifier.size(6.dp))
      Button(onClick = { creating = true }, shape = StreamDekRadius.pill) {
        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.collections_create))
      }
    }

    SettingsSection(stringResource(R.string.collections_import)) {
      Text(
        stringResource(R.string.collections_import_detail),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
      )
      OutlinedTextField(
        value = importText,
        onValueChange = { importText = it },
        modifier = Modifier.fillMaxWidth(),
        minLines = 2,
        maxLines = 5,
        placeholder = { Text("Paste a collection link or JSON") },
      )
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(
          onClick = {
            val raw = importText.substringAfter("data=", importText).trim()
            val count = onImport(raw)
            importMessage = if (count > 0) "Imported $count collection(s)." else "Nothing readable in that text."
            if (count > 0) importText = ""
          },
          enabled = importText.isNotBlank(),
          shape = StreamDekRadius.pill,
        ) { Text(stringResource(R.string.collections_import)) }
        importMessage?.let {
          Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
      }
    }
  }

  if (creating) {
    CollectionEditDialog(
      title = stringResource(R.string.collections_create),
      initialName = "",
      initialEmoji = "",
      initialDescription = "",
      onDismiss = { creating = false },
      onSave = { name, emoji, _ ->
        onCreate(name, emoji)
        creating = false
      },
    )
  }
  editing?.let { collection ->
    CollectionEditDialog(
      title = "Edit collection",
      initialName = collection.name,
      initialEmoji = collection.emoji,
      initialDescription = collection.description,
      onDismiss = { editing = null },
      onSave = { name, emoji, description ->
        onRename(collection.id, name, emoji, description)
        editing = null
      },
      onDelete = {
        onDelete(collection.id)
        editing = null
      },
    )
  }
}

@Composable
private fun CollectionEditDialog(
  title: String,
  initialName: String,
  initialEmoji: String,
  initialDescription: String,
  onDismiss: () -> Unit,
  onSave: (name: String, emoji: String, description: String) -> Unit,
  onDelete: (() -> Unit)? = null,
) {
  var name by rememberSaveable(initialName) { mutableStateOf(initialName) }
  var emoji by rememberSaveable(initialEmoji) { mutableStateOf(initialEmoji) }
  var description by rememberSaveable(initialDescription) { mutableStateOf(initialDescription) }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
          value = name,
          onValueChange = { name = it },
          label = { Text("Name") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = emoji,
          onValueChange = { emoji = it.take(4) },
          label = { Text("Emoji (optional)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = description,
          onValueChange = { description = it },
          label = { Text("Description (optional)") },
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = { if (name.isNotBlank()) onSave(name.trim(), emoji.trim(), description.trim()) },
        enabled = name.isNotBlank(),
      ) { Text("Save") }
    },
    dismissButton = {
      Row {
        if (onDelete != null) {
          TextButton(onClick = onDelete) {
            Text("Delete", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
          }
        }
        TextButton(onClick = onDismiss) { Text("Cancel") }
      }
    },
  )
}

/** Picker shown from a title page: add this title to a folder, or make a new one for it. */
@Composable
internal fun AddToCollectionDialog(
  collections: List<UserCollection>,
  titleName: String,
  onDismiss: () -> Unit,
  onPick: (collectionId: String) -> Unit,
  onCreateAndAdd: (name: String) -> Unit,
) {
  var creating by rememberSaveable { mutableStateOf(false) }
  var newName by rememberSaveable { mutableStateOf("") }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Add to collection") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          titleName,
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        collections.forEach { collection ->
          Row(
            modifier = Modifier.fillMaxWidth().clickable { onPick(collection.id) }.padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            Icon(Icons.Rounded.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            Text(collection.displayName, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Text("${collection.items.size}", style = MaterialTheme.typography.bodySmall)
          }
        }
        if (creating) {
          OutlinedTextField(
            value = newName,
            onValueChange = { newName = it },
            label = { Text("New collection name") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        } else {
          OutlinedButton(onClick = { creating = true }, shape = StreamDekRadius.pill) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("New collection")
          }
        }
      }
    },
    confirmButton = {
      if (creating) {
        Button(
          onClick = { if (newName.isNotBlank()) onCreateAndAdd(newName.trim()) },
          enabled = newName.isNotBlank(),
        ) { Text("Create and add") }
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    },
  )
}
