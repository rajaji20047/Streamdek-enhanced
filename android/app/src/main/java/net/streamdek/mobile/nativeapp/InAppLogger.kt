package net.streamdek.mobile.nativeapp

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-app debug log buffer, modelled on the Infuse debug-logs system.
 *
 * A process-local, in-memory ring buffer: the newest entries are kept, the oldest drop off once
 * the cap is reached. Nothing is ever written to disk, so playback URLs, headers, or account
 * state never leave the running process. The app closing clears the buffer.
 *
 * Logcat stays separate: call sites that need a platform log keep their own android.util.Log
 * call. This buffer is what the Settings > Debug Logs screen shows, copies, and clears.
 */
object InAppLogger {
  enum class Level(val label: String) {
    Debug("Debug"),
    Info("Info"),
    Warn("Warn"),
    Error("Error"),
  }

  data class Entry(
    val timestamp: String,
    val level: Level,
    val tag: String,
    val category: String,
    val message: String,
    val line: String,
  )

  const val DEFAULT_MAX_LOG_LINES = 3_000
  const val MAX_LOG_MESSAGE_CHARS = 2_000

  val maxRetainedEntries: Int = DEFAULT_MAX_LOG_LINES

  private val ringLock = Any()
  private val ring = ArrayDeque<Entry>(DEFAULT_MAX_LOG_LINES)
  private val _entries = MutableStateFlow<List<Entry>>(emptyList())
  val entries: StateFlow<List<Entry>> = _entries.asStateFlow()

  private val timestampFormat = ThreadLocal.withInitial { SimpleDateFormat("HH:mm:ss", Locale.US) }

  fun debug(tag: String, message: String) = log(Level.Debug, tag, message)
  fun info(tag: String, message: String) = log(Level.Info, tag, message)
  fun warn(tag: String, message: String) = log(Level.Warn, tag, message)
  fun error(tag: String, message: String) = log(Level.Error, tag, message)

  fun log(level: Level, tag: String, message: String) {
    if (message.isBlank()) return
    // Debrid API keys and access tokens never reach the buffer, so a copied log can be shared
    // for troubleshooting without handing over the account. Stream addresses stay readable.
    val safe = redactLogMessage(message)
    val trimmed = if (safe.length > MAX_LOG_MESSAGE_CHARS) {
      safe.take(MAX_LOG_MESSAGE_CHARS) + "… (+${safe.length - MAX_LOG_MESSAGE_CHARS} chars)"
    } else {
      safe
    }
    val timestamp = timestampFormat.get()?.format(Date()) ?: "--:--:--"
    val category = deriveCategory(tag)
    val line = "$timestamp [${level.label}] [$tag] $trimmed"
    val entry = Entry(timestamp, level, tag, category, trimmed, line)
    val snapshot = synchronized(ringLock) {
      if (ring.size >= DEFAULT_MAX_LOG_LINES) ring.removeFirst()
      ring.addLast(entry)
      if (_entries.subscriptionCount.value > 0) ring.toList() else null
    }
    if (snapshot != null) _entries.value = snapshot
  }

  fun publishSnapshot() {
    _entries.value = synchronized(ringLock) { ring.toList() }
  }

  fun clear() {
    synchronized(ringLock) { ring.clear() }
    _entries.value = emptyList()
  }

  /** Every retained line, joined — for copy/share flows that build their own text. */
  fun dump(): String = synchronized(ringLock) { ring.joinToString("\n") { it.line } }

  /**
   * The category comes from the tag's root (the part before "/"), so a call site picks its
   * category by the tag it logs with: "Addons/Repository" -> Addon, "Network/Api" -> Network.
   */
  fun deriveCategory(tag: String): String {
    return when (tag.substringBefore("/").lowercase(Locale.US)) {
      "mpv", "exoplayer", "player", "p2p", "pip" -> "Player"
      "streams", "stream", "debrid" -> "Streams"
      "addons", "addon" -> "Addon"
      "plugins", "plugin" -> "Plugin"
      "metadata", "tmdb", "mdblist", "trakt", "simkl" -> "Metadata"
      "network", "http", "datasource", "supabase" -> "Network"
      "app", "auth", "profile", "sync" -> "App"
      "ui", "navigation", "search" -> "UI"
      else -> tag.substringBefore("/").replaceFirstChar { it.titlecase(Locale.US) }.ifBlank { "Other" }
    }
  }
}

private val bearerTokenPattern = Regex("(?i)\\b(Bearer|Basic)\\s+[A-Za-z0-9._~+/=-]+")
private val secretValuePattern = Regex(
  "(?i)\\b(api[_-]?key|access[_-]?token|auth[_-]?token|refresh[_-]?token|token|password|passwd|secret)" +
    "(\"?)\\s*([=:]\\s*)(\"[^\"]*\"|'[^']*'|[^\\s&,;\"']+)",
)

/**
 * Masks credential values in a log message: bearer tokens and `name=value` / `"name": "value"`
 * pairs whose name says the value is a secret. Everything else — hosts, paths, stream
 * addresses — is left exactly as logged.
 */
internal fun redactLogMessage(message: String): String =
  secretValuePattern.replace(
    bearerTokenPattern.replace(message) { match -> match.groupValues[1] + " ***" },
  ) { match ->
    match.groupValues[1] + match.groupValues[2] + match.groupValues[3] + "***"
  }
