package net.streamdek.mobile.nativeapp

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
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
  availableCatalogs: List<CollectionCatalogRef> = emptyList(),
  onSetCatalog: (collectionId: String, ref: CollectionCatalogRef, included: Boolean) -> Unit = { _, _, _ -> },
  onSetCover: (collectionId: String, coverUrl: String?) -> Unit = { _, _ -> },
) {
  val context = LocalContext.current
  var creating by rememberSaveable { mutableStateOf(false) }
  var editing by remember { mutableStateOf<UserCollection?>(null) }
  var openId by rememberSaveable { mutableStateOf<String?>(null) }
  var importText by rememberSaveable { mutableStateOf("") }
  var importMessage by rememberSaveable { mutableStateOf<String?>(null) }
  var catalogPickerFor by remember { mutableStateOf<UserCollection?>(null) }

  LaunchedEffect(stagedImport) {
    val raw = stagedImport ?: return@LaunchedEffect
    val count = onImport(raw)
    importMessage = if (count > 0) context.getString(R.string.collections_imported_count, count) else context.getString(R.string.collections_import_link_unreadable)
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
          val cover = collection.coverUrl?.takeIf { it.isNotBlank() }
          if (cover != null) {
            AsyncImage(
              model = cover,
              contentDescription = null,
              modifier = Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)),
              contentScale = ContentScale.Crop,
            )
          } else {
            Icon(Icons.Rounded.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
          }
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
                append(stringResource(R.string.collections_titles_count, collection.items.size))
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
              context.startActivity(Intent.createChooser(send, context.getString(R.string.collections_share)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
          }) {
            Icon(Icons.Rounded.Share, contentDescription = stringResource(R.string.collections_share))
          }
          IconButton(onClick = { editing = collection }) {
            Text(stringResource(R.string.action_edit), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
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
          TextButton(onClick = { onMove(collection.id, -1) }, enabled = index > 0) { Text(stringResource(R.string.a11y_move_up)) }
          TextButton(onClick = { onMove(collection.id, 1) }, enabled = index < collections.lastIndex) { Text(stringResource(R.string.a11y_move_down)) }
          TextButton(onClick = { onDuplicate(collection.id) }) { Text(stringResource(R.string.collections_duplicate)) }
          val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
          TextButton(onClick = {
            clipboard.setText(androidx.compose.ui.text.AnnotatedString(CollectionsCodec.encode(listOf(collection))))
            importMessage = context.getString(R.string.collections_json_copied)
          }) { Text(stringResource(R.string.collections_copy_json)) }
        }
        if (openId == collection.id) {
          if (collection.catalogRefs.isNotEmpty() || availableCatalogs.isNotEmpty()) {
            Text(
              stringResource(R.string.collections_catalogs),
              modifier = Modifier.padding(start = 36.dp, top = 4.dp, bottom = 4.dp),
              style = MaterialTheme.typography.labelLarge,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.onSurface,
            )
            collection.catalogRefs.forEach { ref ->
              Row(
                modifier = Modifier.fillMaxWidth().padding(start = 36.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  ref.title,
                  modifier = Modifier.weight(1f),
                  style = MaterialTheme.typography.bodyMedium,
                  color = MaterialTheme.colorScheme.onSurface,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                IconButton(onClick = { onSetCatalog(collection.id, ref, false) }) {
                  Icon(
                    Icons.Rounded.Delete,
                    contentDescription = stringResource(R.string.collections_remove_catalog),
                    modifier = Modifier.size(19.dp),
                  )
                }
              }
            }
            TextButton(
              onClick = { catalogPickerFor = collection },
              modifier = Modifier.padding(start = 28.dp),
            ) { Text(stringResource(R.string.collections_choose_catalogs)) }
          }
          if (collection.items.isEmpty()) {
            Text(
              stringResource(R.string.collections_no_titles_yet),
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
                Icon(Icons.Rounded.Delete, contentDescription = stringResource(R.string.collections_remove_title), modifier = Modifier.size(19.dp))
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
        placeholder = { Text(stringResource(R.string.collections_paste_hint)) },
      )
      Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(
          onClick = {
            val raw = importText.substringAfter("data=", importText).trim()
            val count = onImport(raw)
            importMessage = if (count > 0) context.getString(R.string.collections_imported_count, count) else context.getString(R.string.collections_import_nothing_readable)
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
      title = stringResource(R.string.collections_edit),
      initialName = collection.name,
      initialEmoji = collection.emoji,
      initialDescription = collection.description,
      coverOptions = collection.items.flatMap { listOfNotNull(it.backdrop, it.poster) }.distinct(),
      initialCover = collection.coverUrl,
      onDismiss = { editing = null },
      onSave = { name, emoji, description ->
        onRename(collection.id, name, emoji, description)
        editing = null
      },
      onCoverChange = { cover -> onSetCover(collection.id, cover) },
      onDelete = {
        onDelete(collection.id)
        editing = null
      },
    )
  }
  catalogPickerFor?.let { target ->
    // Read the live collection so ticks update as they are toggled.
    val live = collections.firstOrNull { it.id == target.id } ?: target
    AlertDialog(
      onDismissRequest = { catalogPickerFor = null },
      title = { Text(stringResource(R.string.collections_choose_catalogs)) },
      text = {
        Column {
          Text(
            stringResource(R.string.collections_catalogs_detail),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
          )
          LazyColumn(modifier = Modifier.fillMaxWidth()) {
            items(availableCatalogs, key = { it.rowId }) { ref ->
              val included = live.catalogRefs.any { it.rowId == ref.rowId }
              Row(
                modifier = Modifier.fillMaxWidth().clickable { onSetCatalog(live.id, ref, !included) }
                  .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Checkbox(checked = included, onCheckedChange = { onSetCatalog(live.id, ref, it) })
                Text(
                  ref.title,
                  modifier = Modifier.weight(1f),
                  style = MaterialTheme.typography.bodyMedium,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
            }
          }
        }
      },
      confirmButton = {
        Button(onClick = { catalogPickerFor = null }) { Text(stringResource(R.string.collections_done)) }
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
  coverOptions: List<String> = emptyList(),
  initialCover: String? = null,
  onCoverChange: ((String?) -> Unit)? = null,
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
          label = { Text(stringResource(R.string.field_name)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = emoji,
          onValueChange = { emoji = it.take(4) },
          label = { Text(stringResource(R.string.collections_emoji_optional)) },
          singleLine = true,
          modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
          value = description,
          onValueChange = { description = it },
          label = { Text(stringResource(R.string.collections_description_optional)) },
          modifier = Modifier.fillMaxWidth(),
        )
        if (coverOptions.isNotEmpty() && onCoverChange != null) {
          var cover by rememberSaveable(initialCover) { mutableStateOf(initialCover) }
          Text(
            stringResource(R.string.collections_cover),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
          )
          Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedButton(onClick = { cover = null; onCoverChange(null) }) {
              Text(stringResource(R.string.collections_cover_none))
            }
            coverOptions.forEach { url ->
              AsyncImage(
                model = url,
                contentDescription = null,
                modifier = Modifier.size(width = 72.dp, height = 44.dp)
                  .clip(RoundedCornerShape(8.dp))
                  .clickable { cover = url; onCoverChange(url) },
                contentScale = ContentScale.Crop,
                alpha = if (cover == null || cover == url) 1f else 0.45f,
              )
            }
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = { if (name.isNotBlank()) onSave(name.trim(), emoji.trim(), description.trim()) },
        enabled = name.isNotBlank(),
      ) { Text(stringResource(R.string.action_save)) }
    },
    dismissButton = {
      Row {
        if (onDelete != null) {
          TextButton(onClick = onDelete) {
            Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
          }
        }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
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
    title = { Text(stringResource(R.string.collections_add_title)) },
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
            val cover = collection.coverUrl?.takeIf { it.isNotBlank() }
            if (cover != null) {
              AsyncImage(
                model = cover,
                contentDescription = null,
                modifier = Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Crop,
              )
            } else {
              Icon(Icons.Rounded.Folder, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
            }
            Text(collection.displayName, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Text("${collection.items.size}", style = MaterialTheme.typography.bodySmall)
          }
        }
        if (creating) {
          OutlinedTextField(
            value = newName,
            onValueChange = { newName = it },
            label = { Text(stringResource(R.string.collections_new_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
          )
        } else {
          OutlinedButton(onClick = { creating = true }, shape = StreamDekRadius.pill) {
            Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.collections_new))
          }
        }
      }
    },
    confirmButton = {
      if (creating) {
        Button(
          onClick = { if (newName.isNotBlank()) onCreateAndAdd(newName.trim()) },
          enabled = newName.isNotBlank(),
        ) { Text(stringResource(R.string.collections_create_and_add)) }
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
    },
  )
}
