package net.streamdek.mobile.nativeapp

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import java.util.Locale

/** Per-source debrid availability hint shown quietly on stream cards instead of noisy pop-ups. */
internal enum class DebridSourceMark { Preparing, NotAvailable }

/** Account-level debrid problems persisted across restarts (mirrors official `streamdek.debrid.problems`). */
internal enum class DebridAccountProblem { SignInAgain, SubscriptionEnded }

internal object DebridProblemStore {
  private const val PREFS_NAME = "streamdek.debrid.problems"
  private val sourceMarks = mutableStateMapOf<String, DebridSourceMark>()
  private val accountProblems = mutableStateMapOf<String, DebridAccountProblem>()
  @Volatile private var loaded = false

  private fun prefs(context: Context) =
    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun ensureLoaded(context: Context) {
    if (loaded) return
    loaded = true
    prefs(context).all.forEach { (provider, value) ->
      val name = value as? String ?: return@forEach
      DebridAccountProblem.entries.firstOrNull { it.name == name }?.let { problem ->
        accountProblems[provider] = problem
      }
    }
  }

  fun markSource(infoHash: String?, mark: DebridSourceMark) {
    val key = infoHash?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return
    sourceMarks[key] = mark
  }

  fun clearSource(infoHash: String?) {
    val key = infoHash?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return
    sourceMarks.remove(key)
  }

  fun sourceMark(infoHash: String?): DebridSourceMark? {
    val key = infoHash?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() } ?: return null
    return sourceMarks[key]
  }

  fun recordAccountProblem(context: Context, provider: String, problem: DebridAccountProblem) {
    ensureLoaded(context)
    accountProblems[provider] = problem
    prefs(context).edit().putString(provider, problem.name).apply()
  }

  fun clearAccountProblem(context: Context, provider: String) {
    ensureLoaded(context)
    accountProblems.remove(provider)
    prefs(context).edit().remove(provider).apply()
  }

  fun accountProblem(provider: String): DebridAccountProblem? = accountProblems[provider]
}

/** Classifies a raw debrid failure message into an actionable account issue, if any. */
internal fun classifyDebridAccountProblem(message: String): DebridAccountProblem? {
  val lower = message.lowercase(Locale.ROOT)
  return when {
    "expired" in lower || "subscription" in lower || "premium" in lower && ("required" in lower || "ended" in lower) ->
      DebridAccountProblem.SubscriptionEnded
    "bad_token" in lower || "invalid token" in lower || "unauthorized" in lower || "401" in lower || "sign in" in lower || "invalid api" in lower ->
      DebridAccountProblem.SignInAgain
    else -> null
  }
}

/** Detects transient connectivity / backend outage messages so raw errors become calm readable copy. */
internal fun isConnectivityError(message: String?): Boolean {
  val lower = message?.lowercase(Locale.ROOT).orEmpty()
  if (lower.isBlank()) return false
  return "connect timed out" in lower ||
    "connection closed by peer" in lower ||
    "connection refused" in lower ||
    "failed to connect to" in lower ||
    "network is unreachable" in lower ||
    "no address associated with hostname" in lower ||
    "no route to host" in lower ||
    "read timed out" in lower ||
    "software caused connection abort" in lower ||
    "unable to resolve host" in lower ||
    "unknownhostexception" in lower ||
    "sockettimeoutexception" in lower
}

internal fun isServerOutageError(message: String?): Boolean {
  val lower = message?.lowercase(Locale.ROOT).orEmpty()
  if (lower.isBlank()) return false
  return "service_unavailable" in lower ||
    "server down (" in lower ||
    "bad gateway" in lower ||
    "gateway timeout" in lower ||
    Regex("\"reason\"\\s*:\\s*\"database\"").containsMatchIn(lower)
}
