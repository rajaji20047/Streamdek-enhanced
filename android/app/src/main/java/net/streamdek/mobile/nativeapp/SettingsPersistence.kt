package net.streamdek.mobile.nativeapp

import android.content.SharedPreferences
import android.content.Context
import android.util.Log
import net.streamdek.mobile.R
import org.json.JSONObject
import java.util.concurrent.Executors

/** No values, account ids, URLs or credentials are written to diagnostics. */
internal fun settingsDiagnostic(event: String) {
  Log.i("StreamDekSettings", event)
  // The same event also lands in the in-app debug log buffer, so sync and settings
  // diagnostics are visible in Settings > Debug Logs without logcat.
  InAppLogger.info("App/Sync", event)
}

/** Small user-owned settings files outside AppSettingsStore use the same durable write boundary. */
internal fun Context.durableSettingsPreferences(name: String): SharedPreferences =
  DurableSettingsPreferences(applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)).also { preferences ->
    preferences.onWriteFailure = {
      android.os.Handler(android.os.Looper.getMainLooper()).post {
        android.widget.Toast.makeText(applicationContext, R.string.settings_save_failed, android.widget.Toast.LENGTH_LONG).show()
      }
    }
  }

internal fun SharedPreferences.Editor.putSetting(key: String, value: Any?): SharedPreferences.Editor = apply {
  when (value) {
    null -> remove(key)
    is Boolean -> putBoolean(key, value)
    is Int -> putInt(key, value)
    is Long -> putLong(key, value)
    is Float -> putFloat(key, value)
    is String -> putString(key, value)
    is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
    else -> error("Unsupported preference type")
  }
}

/**
 * A value and its retry revision reach disk in the SAME transaction. [commit] writes them before
 * it returns; [SharedPreferences.Editor.apply] queues the same transaction on a background
 * writer, so a toggle updates the screen at once instead of waiting on disk I/O and the storage
 * lock. Downloaded values use [receiving], so a download never creates another upload. An
 * acknowledgement only removes the revision actually sent; an edit during a slow request remains
 * pending.
 */
internal class DurableSettingsPreferences(
  internal val storage: SharedPreferences,
  private val syncedKeys: Set<String> = emptySet(),
  private val diagnostic: (String) -> Unit = ::settingsDiagnostic,
) : SharedPreferences {
  var receiving = false
  var onWriteFailure: (() -> Unit)? = null
  @Volatile var revision = 0L
    private set

  private val overlay = linkedMapOf<String, Any?>()
  private var overlayCleared = false
  private var overlayPending: MutableMap<String, Long>? = null
  private var overlaySequence: Long? = null
  private val acknowledgedRevisions = mutableMapOf<String, Long>()

  private fun overlayEntry(key: String): Pair<Boolean, Any?> = synchronized(storage) {
    if (overlay.containsKey(key)) return@synchronized true to overlay[key]
    if (overlayCleared) return@synchronized true to null
    false to null
  }

  override fun contains(key: String): Boolean = synchronized(storage) {
    val (hit, value) = overlayEntry(key)
    if (hit) value != null else storage.contains(key)
  }

  override fun getAll(): MutableMap<String, *> = synchronized(storage) {
    val result = if (overlayCleared) linkedMapOf<String, Any?>() else storage.all.toMutableMap()
    overlay.forEach { (key, value) -> if (value == null) result.remove(key) else result[key] = value }
    result
  }

  override fun getString(key: String, defValue: String?): String? = synchronized(storage) {
    val (hit, value) = overlayEntry(key)
    if (hit) value as? String ?: defValue else storage.getString(key, defValue)
  }

  @Suppress("UNCHECKED_CAST")
  override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? = synchronized(storage) {
    val (hit, value) = overlayEntry(key)
    if (hit) (value as? Set<String>)?.toSet() ?: defValues else storage.getStringSet(key, defValues)
  }

  override fun getInt(key: String, defValue: Int): Int = synchronized(storage) {
    val (hit, value) = overlayEntry(key)
    if (hit) value as? Int ?: defValue else storage.getInt(key, defValue)
  }

  override fun getLong(key: String, defValue: Long): Long = synchronized(storage) {
    val (hit, value) = overlayEntry(key)
    if (hit) value as? Long ?: defValue else storage.getLong(key, defValue)
  }

  override fun getFloat(key: String, defValue: Float): Float = synchronized(storage) {
    val (hit, value) = overlayEntry(key)
    if (hit) value as? Float ?: defValue else storage.getFloat(key, defValue)
  }

  override fun getBoolean(key: String, defValue: Boolean): Boolean = synchronized(storage) {
    val (hit, value) = overlayEntry(key)
    if (hit) value as? Boolean ?: defValue else storage.getBoolean(key, defValue)
  }

  override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) =
    storage.registerOnSharedPreferenceChangeListener(listener)

  override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) =
    storage.unregisterOnSharedPreferenceChangeListener(listener)

  fun pending(): Map<String, Long> = synchronized(storage) {
    overlayPending?.let { return it.toMap() }
    val raw = if (overlay.containsKey(PENDING)) overlay[PENDING] as? String else storage.getString(PENDING, "{}")
    val document = runCatching { JSONObject(raw.orEmpty()) }.getOrElse {
      diagnostic("pending_metadata_invalid")
      // Recover conservatively: keep the stored choices and retry them.
      return getAll().keys.intersect(syncedKeys).associateWith { 1L }
    }
    document.keys().asSequence().associateWith { document.optLong(it) }
  }

  fun acknowledge(sent: Map<String, Long>) = synchronized(storage) {
    val remaining = pending().toMutableMap()
    sent.forEach { (key, rev) ->
      if (remaining[key] == rev) {
        remaining.remove(key)
      }
      val priorAck = acknowledgedRevisions[key] ?: 0L
      if (rev > priorAck) acknowledgedRevisions[key] = rev
    }
    val encoded = JSONObject(remaining as Map<*, *>).toString()
    overlay[PENDING] = encoded
    overlayPending = remaining.toMutableMap()
    if (!storage.edit().putString(PENDING, encoded).commit()) failed()
  }

  fun markExistingForUpload() {
    val editor = edit()
    all.filterKeys { it in syncedKeys }.forEach { (key, value) -> editor.putSetting(key, value) }
    editor.commit()
  }

  fun migrateOnce() {
    if (getBoolean(MIGRATED, false)) return
    val editor = edit().putBoolean(MIGRATED, true)
    all.filterKeys { it in syncedKeys }.forEach { (key, value) -> editor.putSetting(key, value) }
    editor.commit()
  }

  private fun failed() { diagnostic("disk_write_failed"); onWriteFailure?.invoke() }

  override fun edit(): SharedPreferences.Editor {
    val changes = linkedMapOf<String, Any?>()
    var clear = false
    return object : SharedPreferences.Editor {
      override fun putString(key: String, value: String?) = apply { changes[key] = value }
      override fun putStringSet(key: String, values: Set<String>?) = apply { changes[key] = values?.toSet() }
      override fun putInt(key: String, value: Int) = apply { changes[key] = value }
      override fun putLong(key: String, value: Long) = apply { changes[key] = value }
      override fun putFloat(key: String, value: Float) = apply { changes[key] = value }
      override fun putBoolean(key: String, value: Boolean) = apply { changes[key] = value }
      override fun remove(key: String) = apply { changes[key] = null }
      override fun clear() = apply { clear = true }
      // Stage edits synchronously into the in-memory overlay so reads after apply() never return
      // stale values, while keeping disk commit() queued in order on writeExecutor off the UI thread.
      override fun apply() {
        val wasReceiving = receiving
        val nextSeq: Long?
        synchronized(storage) {
          if (clear) {
            overlay.clear()
            overlayCleared = true
            overlayPending = null
            overlaySequence = null
          }
          changes.forEach { (key, value) -> overlay[key] = value }
          val dirty = changes.keys.intersect(syncedKeys)
          if (!wasReceiving && dirty.isNotEmpty()) {
            val next = (overlaySequence ?: storage.getLong(SEQUENCE, 0)) + 1
            val pendingMap = pending().toMutableMap()
            dirty.forEach { pendingMap[it] = next }
            overlaySequence = next
            overlayPending = pendingMap.toMutableMap()
            overlay[SEQUENCE] = next
            overlay[PENDING] = JSONObject(pendingMap as Map<*, *>).toString()
            nextSeq = next
          } else {
            nextSeq = null
          }
          revision++
        }
        writeExecutor.execute { commitStaged(wasReceiving, clear, changes.toMap(), nextSeq) }
      }
      override fun commit(): Boolean = synchronized(storage) {
        val wasReceiving = receiving
        val dirty = changes.keys.intersect(syncedKeys)
        val nextSeq = if (!wasReceiving && dirty.isNotEmpty()) (overlaySequence ?: storage.getLong(SEQUENCE, 0)) + 1 else null
        val stagedPending = if (nextSeq != null) pending().toMutableMap().apply { dirty.forEach { this[it] = nextSeq } } else null
        if (clear) {
          overlay.clear()
          overlayCleared = true
          overlayPending = null
          overlaySequence = null
        }
        changes.forEach { (key, value) -> overlay[key] = value }
        if (nextSeq != null && stagedPending != null) {
          overlaySequence = nextSeq
          overlayPending = stagedPending.toMutableMap()
          overlay[SEQUENCE] = nextSeq
          overlay[PENDING] = JSONObject(stagedPending as Map<*, *>).toString()
        }
        revision++
        commitStaged(wasReceiving, clear, changes, nextSeq)
      }
      private fun commitStaged(
        wasReceiving: Boolean,
        shouldClear: Boolean,
        stagedChanges: Map<String, Any?>,
        nextSeq: Long?,
      ): Boolean = synchronized(storage) {
        val editor = storage.edit()
        if (shouldClear) editor.clear()
        stagedChanges.forEach { (key, value) -> editor.putSetting(key, value) }
        val dirty = stagedChanges.keys.intersect(syncedKeys)
        var dirtyCount = 0
        if (nextSeq != null && dirty.isNotEmpty()) {
          val diskPending = runCatching {
            val obj = JSONObject(storage.getString(PENDING, "{}").orEmpty())
            obj.keys().asSequence().associateWithTo(linkedMapOf()) { obj.optLong(it) }
          }.getOrElse { linkedMapOf() }
          dirty.forEach { key ->
            val acked = acknowledgedRevisions[key] ?: 0L
            if (acked < nextSeq) {
              diskPending[key] = nextSeq
            }
          }
          dirtyCount = diskPending.size
          val persistedSeq = maxOf(storage.getLong(SEQUENCE, 0), nextSeq)
          editor.putLong(SEQUENCE, persistedSeq).putString(PENDING, JSONObject(diskPending as Map<*, *>).toString())
        }
        editor.commit().also { success ->
          if (!success) failed()
          else if (!wasReceiving && dirty.isNotEmpty() && dirtyCount > 0) {
            diagnostic("local_commit keys=${dirty.size}")
          }
        }
      }
    }
  }

  companion object {
    // One writer for every settings file, so queued transactions land in the order the
    // setters issued them even when they came from different threads.
    private val writeExecutor = Executors.newSingleThreadExecutor { runnable ->
      Thread(runnable, "settings-writer").apply { isDaemon = true }
    }
    const val PENDING = "__settings_pending_v1"
    const val SEQUENCE = "__settings_sequence_v1"
    const val MIGRATED = "__settings_migrated_v1"
  }
}

/** Account cache for synced device preferences; hardware-only preferences stay in the device file. */
internal class RoutedSettingsPreferences(
  private val device: SharedPreferences,
  private val account: SharedPreferences,
  private val accountKeys: Set<String>,
) : SharedPreferences by device {
  private fun source(key: String) = if (key in accountKeys) account else device
  override fun contains(key: String) = source(key).contains(key)
  override fun getAll(): MutableMap<String, *> = (device.all.filterKeys { it !in accountKeys } + account.all.filterKeys { it in accountKeys }).toMutableMap()
  override fun getString(key: String, defValue: String?) = source(key).getString(key, defValue)
  override fun getStringSet(key: String, defValues: Set<String>?) = source(key).getStringSet(key, defValues)
  override fun getInt(key: String, defValue: Int) = source(key).getInt(key, defValue)
  override fun getLong(key: String, defValue: Long) = source(key).getLong(key, defValue)
  override fun getFloat(key: String, defValue: Float) = source(key).getFloat(key, defValue)
  override fun getBoolean(key: String, defValue: Boolean) = source(key).getBoolean(key, defValue)
  override fun edit(): SharedPreferences.Editor {
    val changes = linkedMapOf<String, Any?>()
    var clear = false
    return object : SharedPreferences.Editor {
      override fun putString(key: String, value: String?) = apply { changes[key] = value }
      override fun putStringSet(key: String, values: Set<String>?) = apply { changes[key] = values?.toSet() }
      override fun putInt(key: String, value: Int) = apply { changes[key] = value }
      override fun putLong(key: String, value: Long) = apply { changes[key] = value }
      override fun putFloat(key: String, value: Float) = apply { changes[key] = value }
      override fun putBoolean(key: String, value: Boolean) = apply { changes[key] = value }
      override fun remove(key: String) = apply { changes[key] = null }
      override fun clear() = apply { clear = true }
      private fun buildEditors(): Pair<SharedPreferences.Editor, SharedPreferences.Editor> {
        val scoped = account.edit()
        val local = device.edit()
        if (clear) {
          scoped.clear()
          local.clear()
        }
        changes.forEach { (key, value) ->
          if (key in accountKeys) scoped.putSetting(key, value)
          // Keep the startup theme/locale and backup projection current, too.
          local.putSetting(key, value)
        }
        return scoped to local
      }
      override fun apply() {
        val (scoped, local) = buildEditors()
        scoped.apply()
        local.apply()
      }
      override fun commit(): Boolean {
        val (scoped, local) = buildEditors()
        val saved = scoped.commit()
        return local.commit() && saved
      }
    }
  }
}

internal data class PendingSettingsWrite(
  val files: List<Pair<DurableSettingsPreferences, Map<String, Long>>>,
) {
  val keys = files.flatMap { it.second.keys }.toSet()
  fun acknowledge() = files.forEach { (file, revisions) -> file.acknowledge(revisions) }
}
