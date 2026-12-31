package net.streamdek.mobile.nativeapp

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Offline queue for watchlist, watched, and Continue Watching changes that could not reach the
 * account right away. Mirrors official `streamdek.pending.account.changes` so user edits survive
 * brief dropouts and app restarts instead of being silently reverted.
 */
internal class PendingAccountChanges(context: Context) {
  private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  data class Entry(
    val key: String,
    val kind: String,
    val payloadJson: String,
    val madeAt: Long,
  )

  @Synchronized
  fun enqueue(key: String, kind: String, payload: JSONObject) {
    val entries = loadInternal().filterNot { it.key == key }.toMutableList()
    entries.add(Entry(key = key, kind = kind, payloadJson = payload.toString(), madeAt = System.currentTimeMillis()))
    // Bound growth on permanently unreachable accounts.
    val trimmed = if (entries.size > MAX_ENTRIES) entries.takeLast(MAX_ENTRIES) else entries
    saveInternal(trimmed)
  }

  @Synchronized
  fun remove(key: String) {
    val entries = loadInternal().filterNot { it.key == key }
    saveInternal(entries)
  }

  @Synchronized
  fun all(): List<Entry> = loadInternal()

  @Synchronized
  fun isEmpty(): Boolean = loadInternal().isEmpty()

  private fun loadInternal(): List<Entry> {
    val raw = prefs.getString(KEY_QUEUE, null) ?: return emptyList()
    val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
    return buildList {
      for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val key = obj.optString("key").takeIf { it.isNotBlank() } ?: continue
        val kind = obj.optString("kind").takeIf { it.isNotBlank() } ?: continue
        val payload = obj.optString("payload")
        val madeAt = obj.optLong("madeAt", 0L)
        add(Entry(key, kind, payload, madeAt))
      }
    }
  }

  private fun saveInternal(entries: List<Entry>) {
    val arr = JSONArray()
    entries.forEach { entry ->
      arr.put(
        JSONObject()
          .put("key", entry.key)
          .put("kind", entry.kind)
          .put("payload", entry.payloadJson)
          .put("madeAt", entry.madeAt),
      )
    }
    prefs.edit().putString(KEY_QUEUE, arr.toString()).apply()
  }

  companion object {
    private const val PREFS_NAME = "streamdek.pending.account.changes"
    private const val KEY_QUEUE = "queue"
    private const val MAX_ENTRIES = 100

    const val KIND_WATCHLIST_SET = "watchlist_set"
    const val KIND_WATCHED_MARK = "watched_mark"
    const val KIND_CONTINUE_CLEAR = "continue_clear"

    fun watchlistKey(type: String, id: String): String = "watchlist:${type.lowercase()}:$id"
    fun watchedKey(type: String, id: String): String = "watched:${type.lowercase()}:$id"
    fun continueClearKey(): String = "progress:clear_all"
  }
}
