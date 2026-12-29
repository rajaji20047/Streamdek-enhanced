package net.streamdek.mobile.nativeapp

import android.content.Context
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * User Collections: folders of titles the viewer groups themselves.
 *
 * Stored per profile on the device and carried in profile sync as one JSON string, so the same
 * folders appear on the account's other devices. Import/export uses the same JSON, optionally
 * base64-wrapped for a share link (`streamdek://collection?data=…`), and also reads the
 * Nuvio-style shape (`{name, items:[{type,id,title,poster}]}` / a bare list of such objects)
 * so a collection shared from there imports without hand-editing.
 */
data class CollectionItem(
  val type: String,
  val id: String,
  val title: String,
  val year: String? = null,
  val poster: String? = null,
  val backdrop: String? = null,
) {
  fun toMediaItem(): MediaItem = MediaItem(
    id = id,
    type = type,
    title = title,
    year = year,
    poster = poster,
    backdrop = backdrop,
    rating = null,
    description = "",
  )

  companion object {
    fun from(item: MediaItem): CollectionItem = CollectionItem(
      type = if (item.type == "series") "tv" else item.type,
      id = item.id,
      title = item.title,
      year = item.year,
      poster = item.poster,
      backdrop = item.backdrop,
    )

    fun from(detail: MediaDetail): CollectionItem = CollectionItem(
      type = if (detail.type == "series") "tv" else detail.type,
      id = detail.id,
      title = detail.title,
      year = detail.year,
      poster = detail.poster,
      backdrop = detail.backdrop,
    )
  }
}

/**
 * A catalogue row folded into a collection: [rowId] is the Home catalog row's stable id, [title]
 * the name it carried when chosen, kept so the folder still reads sensibly if the row is later
 * switched off or its add-on removed. The row's current titles join the folder on Home.
 */
data class CollectionCatalogRef(
  val rowId: String,
  val title: String,
)

data class UserCollection(
  val id: String = UUID.randomUUID().toString(),
  val name: String,
  val emoji: String = "",
  val description: String = "",
  val showOnHome: Boolean = true,
  val items: List<CollectionItem> = emptyList(),
  val catalogRefs: List<CollectionCatalogRef> = emptyList(),
  /** Cover artwork chosen from a title in the folder; null keeps the folder icon. */
  val coverUrl: String? = null,
) {
  val displayName: String get() = listOf(emoji, name).filter { it.isNotBlank() }.joinToString(" ")
}

object CollectionsCodec {
  fun encode(collections: List<UserCollection>): String {
    val array = JSONArray()
    collections.forEach { collection ->
      val items = JSONArray()
      collection.items.forEach { item ->
        items.put(
          JSONObject()
            .put("type", item.type)
            .put("id", item.id)
            .put("title", item.title)
            .put("year", item.year ?: JSONObject.NULL)
            .put("poster", item.poster ?: JSONObject.NULL)
            .put("backdrop", item.backdrop ?: JSONObject.NULL),
        )
      }
      val catalogs = JSONArray()
      collection.catalogRefs.forEach { ref ->
        catalogs.put(JSONObject().put("rowId", ref.rowId).put("title", ref.title))
      }
      array.put(
        JSONObject()
          .put("id", collection.id)
          .put("name", collection.name)
          .put("emoji", collection.emoji)
          .put("description", collection.description)
          .put("showOnHome", collection.showOnHome)
          .put("coverUrl", collection.coverUrl ?: JSONObject.NULL)
          .put("items", items)
          .put("catalogRefs", catalogs),
      )
    }
    return JSONObject().put("collections", array).toString()
  }

  /** Reads our shape, a bare list, one collection object, or base64 of any of those. */
  fun decode(raw: String): List<UserCollection> {
    val text = raw.trim()
    if (text.isBlank()) return emptyList()
    val jsonText = if (text.startsWith("{") || text.startsWith("[")) {
      text
    } else {
      runCatching {
        String(Base64.decode(text, Base64.URL_SAFE or Base64.NO_WRAP), Charsets.UTF_8)
      }.getOrNull() ?: return emptyList()
    }
    val objects = mutableListOf<JSONObject>()
    runCatching {
      when {
        jsonText.trimStart().startsWith("[") -> {
          val array = JSONArray(jsonText)
          for (i in 0 until array.length()) array.optJSONObject(i)?.let { objects += it }
        }
        else -> {
          val root = JSONObject(jsonText)
          val nested = root.optJSONArray("collections")
          if (nested != null) {
            for (i in 0 until nested.length()) nested.optJSONObject(i)?.let { objects += it }
          } else {
            objects += root
          }
        }
      }
    }.getOrElse { return emptyList() }
    return objects.mapNotNull { parseCollection(it) }
  }

  private fun parseCollection(json: JSONObject): UserCollection? {
    val name = json.optString("name").ifBlank { json.optString("title") }.trim()
    if (name.isBlank()) return null
    // Older exports have no catalogRefs/coverUrl at all; both simply default empty/null.
    // A "catalogs" array whose entries carry a rowId is catalogue refs; one whose entries
    // look like titles is the older Nuvio-style title list.
    val catalogsArray = json.optJSONArray("catalogRefs") ?: json.optJSONArray("catalogs")
    val catalogRefs = buildList {
      if (catalogsArray != null) {
        for (i in 0 until catalogsArray.length()) {
          val entry = catalogsArray.optJSONObject(i) ?: continue
          val rowId = entry.optString("rowId").ifBlank { entry.optString("catalogId") }
          if (rowId.isBlank()) continue
          add(
            CollectionCatalogRef(
              rowId = rowId,
              title = entry.optString("title").ifBlank { entry.optString("name") }.ifBlank { rowId },
            ),
          )
        }
      }
    }.distinctBy { it.rowId }
    val itemsArray = json.optJSONArray("items")
      ?: json.optJSONArray("titles")
      ?: json.optJSONArray("catalogs")?.takeIf { catalogRefs.isEmpty() }
      ?: JSONArray()
    val items = buildList {
      for (i in 0 until itemsArray.length()) {
        val entry = itemsArray.optJSONObject(i) ?: continue
        val id = entry.optString("id").ifBlank { entry.optString("tmdbId") }
          .ifBlank { entry.optString("imdbId") }
        if (id.isBlank()) continue
        val type = when (entry.optString("type").lowercase()) {
          "tv", "series", "show" -> "tv"
          else -> "movie"
        }
        add(
          CollectionItem(
            type = type,
            id = id,
            title = entry.optString("title").ifBlank { entry.optString("name") },
            year = entry.optString("year").ifBlank { null },
            poster = entry.optString("poster").ifBlank { entry.optString("posterUrl") }.ifBlank { null },
            backdrop = entry.optString("backdrop").ifBlank { entry.optString("backdropUrl") }.ifBlank { null },
          ),
        )
      }
    }.distinctBy { it.type + ":" + it.id }
    return UserCollection(
      id = json.optString("id").ifBlank { UUID.randomUUID().toString() },
      name = name,
      emoji = json.optString("emoji"),
      description = json.optString("description"),
      showOnHome = if (json.has("showOnHome")) json.optBoolean("showOnHome") else true,
      items = items,
      catalogRefs = catalogRefs,
      coverUrl = json.optString("coverUrl").ifBlank { json.optString("cover") }.ifBlank { null },
    )
  }

  fun shareData(collection: UserCollection): String =
    Base64.encodeToString(
      encode(listOf(collection)).toByteArray(Charsets.UTF_8),
      Base64.URL_SAFE or Base64.NO_WRAP,
    )
}

object CollectionsStore {
  private const val PREFERENCES = "streamdek_collections"

  private fun key(profileId: String?): String = "collections_" + (profileId ?: "guest")

  fun load(context: Context, profileId: String?): List<UserCollection> {
    val raw = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
      .getString(key(profileId), null) ?: return emptyList()
    return CollectionsCodec.decode(raw)
  }

  fun save(context: Context, profileId: String?, collections: List<UserCollection>) {
    context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
      .edit()
      .putString(key(profileId), CollectionsCodec.encode(collections))
      .apply()
  }
}
