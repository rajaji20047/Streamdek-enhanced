package net.streamdek.mobile.nativeapp

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Content advisories for the opening overlay: the parents-guide categories and severities the
 * official app shows briefly when a title starts, read from the same service it uses
 * (api.tiffara.com, keyed by IMDb id). Only the voted severity per category is kept — the
 * review text stays behind, both for size and because it spoils.
 */
internal data class AdvisoryWarning(val category: String, val severity: String)

private const val tiffaraTag = "TiffaraAdvisories"

/** Display order, matching the parents guide's own. */
private val advisoryCategoryOrder = listOf(
  "SEXUAL_CONTENT",
  "VIOLENCE",
  "PROFANITY",
  "ALCOHOL_DRUGS",
  "FRIGHTENING_INTENSE_SCENES",
)

private var tiffaraClientRef: OkHttpClient? = null

@Synchronized
private fun tiffaraHttpClient(context: android.content.Context?): OkHttpClient =
  tiffaraClientRef ?: OkHttpClient.Builder()
    .dns { hostname -> (context?.let { StreamDekDns.shared(it) } ?: StreamDekDns.sharedOrNull() ?: okhttp3.Dns.SYSTEM).lookup(hostname) }
    .connectTimeout(4, TimeUnit.SECONDS)
    .readTimeout(5, TimeUnit.SECONDS)
    .callTimeout(8, TimeUnit.SECONDS)
    .build()
    .also { tiffaraClientRef = it }

/** One answer per title per run is plenty; misses are remembered too. */
private val advisoryCache = LinkedHashMap<String, List<AdvisoryWarning>>()
private const val ADVISORY_CACHE_SIZE = 128

@Synchronized
private fun cachedAdvisories(imdbId: String): List<AdvisoryWarning>? = advisoryCache[imdbId]

@Synchronized
private fun cacheAdvisories(imdbId: String, warnings: List<AdvisoryWarning>) {
  if (advisoryCache.size >= ADVISORY_CACHE_SIZE) {
    advisoryCache.keys.firstOrNull()?.let(advisoryCache::remove)
  }
  advisoryCache[imdbId] = warnings
}

/**
 * The warnings worth showing for [imdbId]: each category's most-voted severity, with "none"
 * dropped. Empty when the service has nothing, cannot be reached, or every category voted none.
 */
internal suspend fun fetchContentAdvisories(
  imdbId: String?,
  context: android.content.Context? = null,
): List<AdvisoryWarning> {
  val id = imdbId?.trim()?.takeIf { it.startsWith("tt") } ?: return emptyList()
  cachedAdvisories(id)?.let { return it }
  val warnings = withContext(Dispatchers.IO) {
    withTimeoutOrNull(8_000) {
      runCatching {
        val request = Request.Builder()
          .url("https://api.tiffara.com/titles/$id/parentsGuide")
          .header("Accept", "application/json")
          .build()
        tiffaraHttpClient(context).newCall(request).execute().use { response ->
          if (!response.isSuccessful) {
            Log.w(tiffaraTag, "$id: HTTP ${response.code}")
            return@use emptyList()
          }
          parseContentAdvisories(JSONObject(response.body?.string().orEmpty()))
        }
      }.onFailure {
        Log.w(tiffaraTag, "$id: ${it.message}")
      }.getOrDefault(emptyList())
    } ?: emptyList()
  }
  cacheAdvisories(id, warnings)
  return warnings
}

internal fun parseContentAdvisories(json: JSONObject): List<AdvisoryWarning> {
  val guide = json.optJSONArray("parentsGuide") ?: return emptyList()
  val byCategory = mutableMapOf<String, String>()
  for (index in 0 until guide.length()) {
    val entry = guide.optJSONObject(index) ?: continue
    val category = entry.optString("category").uppercase()
    if (category !in advisoryCategoryOrder) continue
    val breakdowns = entry.optJSONArray("severityBreakdowns") ?: continue
    var bestLevel: String? = null
    var bestVotes = -1
    for (b in 0 until breakdowns.length()) {
      val breakdown = breakdowns.optJSONObject(b) ?: continue
      val level = breakdown.optString("severityLevel").lowercase()
      val votes = breakdown.optInt("voteCount", 0)
      if (level in setOf("none", "mild", "moderate", "severe") && votes > bestVotes) {
        bestLevel = level
        bestVotes = votes
      }
    }
    if (bestLevel != null && bestLevel != "none") byCategory[category] = bestLevel
  }
  return advisoryCategoryOrder.mapNotNull { category ->
    byCategory[category]?.let { AdvisoryWarning(category, it) }
  }
}
