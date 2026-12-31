package net.streamdek.mobile.nativeapp

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

internal enum class FleeksVideoFit(val key: String) {
  Fill("fill"),
  Whole("whole"),
  Cinematic("cinematic");

  companion object {
    fun fromKey(key: String?): FleeksVideoFit =
      entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: Fill
  }
}

internal enum class FleeksCategory(val key: String) {
  ForYou("for_you"),
  Trending("trending"),
  New("new"),
  Upcoming("upcoming"),
  Catalogs("catalogs");

  companion object {
    fun fromKey(key: String?): FleeksCategory =
      entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: ForYou
  }
}

internal data class FleeksFilters(
  val mediaType: String = "all", // "all", "movie", "tv"
  val genre: String? = null,
  val minRating: Int = 0, // 0, 5, 6, 7, 8
  val decade: Int = 0, // 0 = any, 1990, 2000, 2010, 2020
  val unwatchedOnly: Boolean = false,
  val trailersOnly: Boolean = false,
  val selectedCatalogIds: Set<String> = emptySet(),
) {
  val activeCount: Int
    get() = listOf(
      mediaType != "all",
      !genre.isNullOrBlank(),
      minRating > 0,
      decade > 0,
      unwatchedOnly,
      trailersOnly,
      selectedCatalogIds.isNotEmpty(),
    ).count { it }
}

/**
 * Local preferences and discovery history for StreamDek Fleeks.
 * Hidden ("Not interested") and recently discovered titles live in `streamdek_fleeks_lists`,
 * matching the official APK's storage name.
 */
internal class FleeksPrefs(context: Context) {
  private val settingsPrefs = context.applicationContext.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
  private val listsPrefs = context.applicationContext.getSharedPreferences(LISTS_PREFS, Context.MODE_PRIVATE)

  var autoplay by mutableStateOf(settingsPrefs.getBoolean(KEY_AUTOPLAY, true))
    private set
  var startMuted by mutableStateOf(settingsPrefs.getBoolean(KEY_MUTED, true))
    private set
  var wifiOnly by mutableStateOf(settingsPrefs.getBoolean(KEY_WIFI_ONLY, false))
    private set
  var posterMode by mutableStateOf(settingsPrefs.getBoolean(KEY_POSTER_MODE, false))
    private set
  var autoCondense by mutableStateOf(settingsPrefs.getBoolean(KEY_AUTO_CONDENSE, true))
    private set
  var videoFit by mutableStateOf(FleeksVideoFit.fromKey(settingsPrefs.getString(KEY_VIDEO_FIT, FleeksVideoFit.Fill.key)))
    private set
  var hiddenIds by mutableStateOf(loadStringSet(KEY_HIDDEN))
    private set
  var recentCount by mutableStateOf(loadRecent().size)
    private set

  fun updateAutoplay(value: Boolean) {
    autoplay = value
    settingsPrefs.edit().putBoolean(KEY_AUTOPLAY, value).apply()
  }

  fun updateStartMuted(value: Boolean) {
    startMuted = value
    settingsPrefs.edit().putBoolean(KEY_MUTED, value).apply()
  }

  fun updateWifiOnly(value: Boolean) {
    wifiOnly = value
    settingsPrefs.edit().putBoolean(KEY_WIFI_ONLY, value).apply()
  }

  fun updatePosterMode(value: Boolean) {
    posterMode = value
    settingsPrefs.edit().putBoolean(KEY_POSTER_MODE, value).apply()
  }

  fun updateAutoCondense(value: Boolean) {
    autoCondense = value
    settingsPrefs.edit().putBoolean(KEY_AUTO_CONDENSE, value).apply()
  }

  fun updateVideoFit(value: FleeksVideoFit) {
    videoFit = value
    settingsPrefs.edit().putString(KEY_VIDEO_FIT, value.key).apply()
  }

  fun hideTitle(item: MediaItem) {
    val key = titleKey(item)
    if (key in hiddenIds) return
    val next = hiddenIds + key
    hiddenIds = next
    saveStringSet(KEY_HIDDEN, next)
  }

  fun isHidden(item: MediaItem): Boolean = titleKey(item) in hiddenIds

  fun clearHidden() {
    hiddenIds = emptySet()
    listsPrefs.edit().remove(KEY_HIDDEN).apply()
  }

  fun recordRecent(item: MediaItem) {
    val key = titleKey(item)
    val current = loadRecent().filterNot { it.optString("key") == key }.toMutableList()
    current.add(
      0,
      JSONObject()
        .put("key", key)
        .put("id", item.id)
        .put("type", item.type)
        .put("title", item.title)
        .put("at", System.currentTimeMillis()),
    )
    val trimmed = current.take(MAX_RECENT)
    val arr = JSONArray()
    trimmed.forEach { arr.put(it) }
    listsPrefs.edit().putString(KEY_RECENT, arr.toString()).apply()
    recentCount = trimmed.size
  }

  fun clearRecent() {
    listsPrefs.edit().remove(KEY_RECENT).apply()
    recentCount = 0
  }

  private fun loadRecent(): List<JSONObject> {
    val raw = listsPrefs.getString(KEY_RECENT, null) ?: return emptyList()
    val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
    return buildList {
      for (i in 0 until arr.length()) {
        arr.optJSONObject(i)?.let(this::add)
      }
    }
  }

  private fun loadStringSet(key: String): Set<String> {
    val raw = listsPrefs.getString(key, null) ?: return emptySet()
    val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptySet()
    return buildSet {
      for (i in 0 until arr.length()) {
        arr.optString(i).takeIf { it.isNotBlank() }?.let(this::add)
      }
    }
  }

  private fun saveStringSet(key: String, values: Set<String>) {
    val arr = JSONArray()
    values.forEach { arr.put(it) }
    listsPrefs.edit().putString(key, arr.toString()).apply()
  }

  companion object {
    private const val SETTINGS_PREFS = "streamdek_fleeks_settings"
    private const val LISTS_PREFS = "streamdek_fleeks_lists"
    private const val KEY_AUTOPLAY = "fleeks_autoplay"
    private const val KEY_MUTED = "fleeks_muted"
    private const val KEY_WIFI_ONLY = "fleeks_wifi_only"
    private const val KEY_POSTER_MODE = "fleeks_poster_mode"
    private const val KEY_AUTO_CONDENSE = "fleeks_auto_condense"
    private const val KEY_VIDEO_FIT = "fleeks_video_fit"
    private const val KEY_HIDDEN = "hidden_titles"
    private const val KEY_RECENT = "recently_discovered"
    private const val MAX_RECENT = 60

    fun titleKey(item: MediaItem): String = "${item.type.lowercase()}:${item.id}"
  }
}
