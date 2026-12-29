package net.streamdek.mobile.debrid
import net.streamdek.mobile.nativeapp.InAppLogger

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout

private const val TAG = "StreamDekDebrid"

/** How long a provider is left alone after it answers "too many requests". */
private const val RATE_LIMIT_COOLDOWN_MS = 60_000L

/**
 * Overall bound on one resolve: without it, six providers polling 30–60s each in turn stall a
 * source for ~5 minutes before a cached backup is ever reached. 120s still lets the first
 * provider finish its full readiness poll and a second provider be tried.
 */
private const val RESOLVE_TIMEOUT_MS = 120_000L

/** A resolved source, and which service produced it. */
data class DebridResolvedStream(val provider: String, val link: DebridStreamLink)

data class DebridResolution(val stream: DebridResolvedStream?, val failures: List<DebridFailure>)

/**
 * The device's own premium services, asked in the account holder's chosen order.
 *
 * This is the on-device half of "stream directly": rather than posting an info-hash to StreamDek
 * and having a server contact Real-Debrid on the viewer's behalf, the phone holds the keys and
 * makes those calls itself. The order, the cooldowns, the file picking and the failure codes all
 * match the server-side manager, so an account switched between the two modes behaves the same.
 */
class DebridManager private constructor(private val providers: List<DebridProviderClient>) {

  companion object {
    /**
     * Cooldowns are process-wide rather than per-manager: a rate limit belongs to the API key,
     * and a manager rebuilt on the next screen would otherwise walk straight back into it.
     */
    private val cooldownUntil = mutableMapOf<String, Long>()

    /**
     * Builds from what this device has stored, honouring priority and skipping disabled ones.
     * Cloud-Manager-only services are skipped here: this manager is the playback/source-check
     * path, and that toggle exists precisely to keep a service out of it.
     */
    fun fromStoredKeys(context: Context): DebridManager {
      val clients = DebridKeyStore.load(context)
        .filter { it.enabled && !it.cloudOnly && it.apiKey.isNotBlank() }
        .sortedBy { it.priority }
        .mapNotNull { stored ->
          if (stored.provider == "real-debrid" && stored.refreshToken != null) {
            RealDebridClient(stored.apiKey) { renewRealDebrid(context, stored) }
          } else {
            build(stored.provider, stored.apiKey)
          }
        }
      return DebridManager(clients)
    }

    /**
     * Renews a Real-Debrid token and writes it back, so the next launch starts with a live one.
     *
     * Persisting matters as much as renewing: a token refreshed only in memory would be renewed
     * again on every cold start, and the refresh token Real-Debrid hands back each time would be
     * thrown away with it.
     */
    private suspend fun renewRealDebrid(context: Context, stored: DebridKeyStore.StoredKey): String? {
      val clientId = stored.oauthClientId ?: return null
      val clientSecret = stored.oauthClientSecret ?: return null
      val refreshToken = stored.refreshToken ?: return null
      val renewed = runCatching {
        RealDebridDeviceAuth.refresh(clientId, clientSecret, refreshToken)
      }.getOrElse {
        Log.w(TAG, "Real-Debrid token could not be renewed: ${it.message}")
        InAppLogger.warn("Streams/Debrid", "Real-Debrid token could not be renewed: ${it.message}")
        return null
      }
      val updated = DebridKeyStore.load(context).map { key ->
        if (key.provider != "real-debrid") key
        else key.copy(apiKey = renewed.accessToken, refreshToken = renewed.refreshToken)
      }
      DebridKeyStore.save(context, updated)
      return renewed.accessToken
    }

    /** One service's client for Cloud Manager, cloud-only services included. */
    fun cloudClient(context: Context, provider: String): DebridProviderClient? {
      val stored = DebridKeyStore.load(context).firstOrNull { it.provider == provider && it.apiKey.isNotBlank() }
        ?: return null
      return if (stored.provider == "real-debrid" && stored.refreshToken != null) {
        RealDebridClient(stored.apiKey) { renewRealDebrid(context, stored) }
      } else {
        build(stored.provider, stored.apiKey)
      }
    }

    fun build(provider: String, apiKey: String): DebridProviderClient? = when (provider) {
      "real-debrid" -> RealDebridClient(apiKey)
      "alldebrid" -> AllDebridClient(apiKey)
      "premiumize" -> PremiumizeClient(apiKey)
      "torbox" -> TorBoxClient(apiKey)
      "debrid-link" -> DebridLinkClient(apiKey)
      "deepbrid" -> DeepbridClient(apiKey)
      else -> null
    }

    @Synchronized
    private fun isCoolingDown(provider: String): Boolean =
      (cooldownUntil[provider] ?: 0L) > System.currentTimeMillis()

    @Synchronized
    private fun markRateLimited(provider: String) {
      cooldownUntil[provider] = System.currentTimeMillis() + RATE_LIMIT_COOLDOWN_MS
    }
  }

  val hasProviders: Boolean get() = providers.isNotEmpty()

  val providerNames: List<String> get() = providers.map { it.name }

  /**
   * Every provider asked at once for the whole list of hashes, merged into hash -> provider names.
   *
   * Sorted by the account holder's priority so the first entry is the service that would actually
   * serve it — the badge and the stream ordering both read that.
   */
  suspend fun checkCacheAll(
    infoHashes: List<String>,
    names: Map<String, String> = emptyMap(),
  ): Map<String, List<String>> {
    if (infoHashes.isEmpty() || !hasProviders) return emptyMap()

    // Only the providers that can answer. One that cannot is not evidence of anything, and asking
    // it costs a round trip per stream list to be told nothing.
    val answerable = providers.filter { it.supportsCacheCheck }
    if (answerable.isEmpty()) return emptyMap()

    val answers = coroutineScope {
      answerable.map { provider ->
        async {
          provider.name to runCatching { provider.checkCache(infoHashes, names) }.getOrElse { emptyMap() }
        }
      }.awaitAll()
    }

    val merged = mutableMapOf<String, MutableList<String>>()
    infoHashes.forEach { hash -> merged[hash.lowercase()] = mutableListOf() }
    answers.forEach { (providerName, result) ->
      result.forEach { (hash, cached) ->
        if (cached) merged[hash.lowercase()]?.add(providerName)
      }
    }

    val order = providerNames
    val answer = merged.mapValues { (_, list) -> list.sortedBy { order.indexOf(it) } }.filterValues { it.isNotEmpty() }
    // Per provider, so a service reporting everything as cached can be told apart from one whose
    // shared cache genuinely holds most of what a stream list offers.
    answers.forEach { (providerName, result) ->
      Log.d(TAG, "cache check: $providerName held ${result.count { it.value }} of ${infoHashes.size}")
      InAppLogger.debug("Streams/Debrid", "cache check: $providerName held ${result.count { it.value }} of ${infoHashes.size}")
    }
    return answer
  }

  /**
   * The providers in the order [resolve] would try them for this hash, as names.
   *
   * The provider that already holds the hash comes first, then the rest in the account holder's
   * priority order; providers cooling down after a rate limit are left out, because [resolve]
   * skips them instead of trying them. Read-only: it asks the same cache question [resolve]
   * asks first, but adds no magnet and starts no transfer.
   *
   * Suspends because finding the cached provider is a cache check, which is network work — call
   * it once per hash, not per frame. Returns an empty list when no providers are configured.
   */
  suspend fun effectiveResolveOrder(infoHash: String, filename: String?): List<String> {
    val preferred = bestCachedProvider(infoHash, filename)
    val ordered = listOfNotNull(preferred) + providers.filterNot { it === preferred }
    return ordered.filterNot { isCoolingDown(it.name) }.map { it.name }
  }

  /** The first provider, in priority order, that already holds this hash. */
  private suspend fun bestCachedProvider(infoHash: String, filename: String?): DebridProviderClient? {
    // Passed straight through: a provider matching on hash ignores it, and the one that can only
    // match on name is otherwise forced to answer "not cached" and lose its turn at the front.
    val names = filename?.let { mapOf(infoHash.lowercase() to it) }.orEmpty()
    for (provider in providers) {
      // A provider that cannot answer keeps its place in the resolve order below; it just cannot
      // win the head start, and asking it would only spend a library walk to hear "no".
      if (!provider.supportsCacheCheck || isCoolingDown(provider.name)) continue
      val cached = runCatching { provider.checkCache(listOf(infoHash), names) }.getOrNull() ?: continue
      if (cached[infoHash.lowercase()] == true) return provider
    }
    return null
  }

  /**
   * Turns an info-hash into something playable, trying the cached provider first and then the
   * rest in order.
   *
   * @param filename the add-on's filename hint, used to pick the right file out of an episode pack
   */
  suspend fun resolve(infoHash: String, magnetLink: String, filename: String?): DebridResolution {
    if (!hasProviders) {
      return DebridResolution(
        stream = null,
        failures = listOf(DebridFailure("none", DebridFailureCode.NotConfigured, "No premium services connected")),
      )
    }

    val preferred = bestCachedProvider(infoHash, filename)
    val ordered = listOfNotNull(preferred) + providers.filterNot { it === preferred }
    val failures = mutableListOf<DebridFailure>()
    var lastProvider: String? = null
    var resolved: DebridResolution? = null

    try {
      withTimeout(RESOLVE_TIMEOUT_MS) {
        for (provider in ordered) {
          lastProvider = provider.name
          if (isCoolingDown(provider.name)) {
            failures += DebridFailure(
              provider.name,
              DebridFailureCode.RateLimited,
              "Provider is temporarily cooling down after a rate limit response",
            )
            continue
          }

          try {
            Log.d(TAG, "resolve: sending $infoHash to ${provider.name}")
            InAppLogger.debug("Streams/Debrid", "resolve: sending $infoHash to ${provider.name}")
            val torrentId = provider.addMagnet(magnetLink)
            val links = provider.getStreamLinks(torrentId)
            Log.d(TAG, "resolve: ${provider.name} accepted as $torrentId and returned ${links.size} link(s)")
            InAppLogger.debug("Streams/Debrid", "resolve: ${provider.name} accepted as $torrentId and returned ${links.size} link(s)")
            if (links.isEmpty()) {
              // The magnet was accepted, so the provider is fetching it on its own servers — it just
              // did not finish inside the readiness window. Reporting that as a plain failure was
              // actively misleading: the viewer saw "could not be resolved" while a transfer they did
              // not ask for was starting on their account.
              failures += DebridFailure(provider.name, DebridFailureCode.Downloading, DOWNLOADING_MESSAGE)
              continue
            }

            val best = pickBestLink(links, filename)
            resolved = DebridResolution(DebridResolvedStream(provider.name, best), failures)
            return@withTimeout
          } catch (error: DebridNotReadyException) {
            failures += DebridFailure(provider.name, DebridFailureCode.Downloading, DOWNLOADING_MESSAGE)
          } catch (error: Throwable) {
            // The resolve timeout (and any outer cancellation) must reach the withTimeout
            // handler below instead of being recorded as one more provider failure.
            if (error is CancellationException) throw error
            val failure = debridFailureFor(provider.name, error)
            if (failure.code == DebridFailureCode.RateLimited) markRateLimited(provider.name)
            Log.w(TAG, "resolve via ${provider.name} failed: ${error.message}")
            InAppLogger.warn("Streams/Debrid", "resolve via ${provider.name} failed: ${error.message}")
            failures += failure
          }
        }
      }
    } catch (error: TimeoutCancellationException) {
      // Only this timeout is caught: an outer cancellation still propagates as CancellationException.
      failures += DebridFailure(
        lastProvider ?: "debrid",
        DebridFailureCode.Timeout,
        "Debrid resolve timed out after ${RESOLVE_TIMEOUT_MS / 1000} seconds",
      )
    }

    return resolved ?: DebridResolution(stream = null, failures = failures)
  }

  /** Unrestricts a premium hoster URL with the highest-priority provider that can. */
  suspend fun unrestrict(url: String): DebridResolution {
    val failures = mutableListOf<DebridFailure>()
    for (provider in providers) {
      try {
        return DebridResolution(DebridResolvedStream(provider.name, provider.unrestrictLink(url)), failures)
      } catch (error: Throwable) {
        failures += debridFailureFor(provider.name, error)
      }
    }
    return DebridResolution(stream = null, failures = failures)
  }
}

internal const val DOWNLOADING_MESSAGE =
  "Not cached yet — your debrid service has started downloading it. Try this source again in a few minutes."

private val VIDEO_EXTENSIONS = listOf(".mkv", ".mp4", ".avi", ".mov", ".m4v", ".ts", ".wmv")

internal fun isVideoFile(filename: String): Boolean =
  VIDEO_EXTENSIONS.any { filename.lowercase().endsWith(it) }

/**
 * Which of a torrent's files is the one that was asked for.
 *
 * An exact filename match first, then a match on the name without its extension, and only then the
 * largest video. The fallbacks matter for episode packs, where every file is a plausible video and
 * only the name says which episode; the largest-file rule alone would hand back whichever episode
 * happened to be biggest.
 */
internal fun pickBestLink(links: List<DebridStreamLink>, filename: String?): DebridStreamLink {
  val videoLinks = links.filter { isVideoFile(it.filename) }

  if (!filename.isNullOrBlank()) {
    videoLinks.firstOrNull { it.filename.equals(filename, ignoreCase = true) }?.let { return it }
    val stem = filename.substringBeforeLast('.').lowercase()
    if (stem.length > 4) {
      videoLinks.firstOrNull { it.filename.lowercase().contains(stem) }?.let { return it }
    }
  }

  return videoLinks.maxByOrNull { it.filesize } ?: links.first()
}

/**
 * Reads a provider's error and decides what to tell the viewer.
 *
 * The wording of these messages is load-bearing: providers report a dead subscription, an
 * unsupported host and a rate limit in prose rather than in a status code, so the text is what
 * distinguishes "renew your subscription" from "try again shortly".
 */
internal fun debridFailureFor(provider: String, error: Throwable): DebridFailure {
  val message = error.message ?: "Unknown Debrid error"
  val upper = message.uppercase()
  val status = (error as? DebridHttpException)?.statusCode

  val code = when {
    status == 429 || upper.contains("RATE LIMIT") || upper.contains("TOO MANY REQUESTS") -> DebridFailureCode.RateLimited
    status == 401 || status == 403 || upper.contains("ACCESS DENIED") || upper.contains("FORBIDDEN") -> DebridFailureCode.AccessDenied
    upper.contains("PREMIUM") || upper.contains("SUBSCRIPTION") || upper.contains("EXPIRED") -> DebridFailureCode.SubscriptionRequired
    upper.contains("UNSUPPORTED") || upper.contains("HOSTER") || upper.contains("HOST") -> DebridFailureCode.UnsupportedHost
    upper.contains("TIMEOUT") || upper.contains("TIMED OUT") -> DebridFailureCode.Timeout
    status != null && status >= 500 -> DebridFailureCode.UpstreamError
    else -> DebridFailureCode.Unknown
  }
  return DebridFailure(provider, code, message)
}
