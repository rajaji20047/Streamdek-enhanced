package net.streamdek.mobile.nativeapp

import android.util.Log
import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.DubStatus
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.LiveStreamLoadResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.AnimeSearchResponse
import com.lagradost.cloudstream3.LoadResponse.Companion.getImdbId
import com.lagradost.cloudstream3.LoadResponse.Companion.getTMDbId
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageData
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.MovieLoadResponse
import com.lagradost.cloudstream3.MovieSearchResponse
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvSeriesSearchResponse
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.utils.DrmExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap

/**
 * Turns a loaded CloudStream provider into StreamDek streams.
 *
 * CloudStream providers are title-driven scrapers, not id lookups: there is no "give me sources
 * for TMDB 603" entry point. The flow every provider expects is search(title) -> load(url) ->
 * loadLinks(data), and the episode a series request means is only identifiable *after* load(),
 * from the season/episode numbers on the returned [Episode] list. That whole walk lives here so
 * the rest of the app can keep asking for streams by media id the way it does for Stremio add-ons
 * and JS plugins.
 */
object CloudStreamProviderBridge {
  // The viewer's opt-in for adult CloudStream collections, read from the manager. The content
  // filters below must not strip an allowed adult provider's rows and results.
  private val allowAdultCollections: Boolean
    get() = CloudStreamPlugins.isInitialized && CloudStreamPlugins.manager.allowAdultCollections
  private const val TAG = "CloudStreamBridge"
  private const val PROVIDER_TIMEOUT_MS = 45_000L
  private const val MAX_PARALLEL_PROVIDERS = 4
  private const val MAX_CANDIDATES_PER_PROVIDER = 6

  data class StreamRequest(
    val title: String,
    val year: Int?,
    val type: String,
    val season: Int? = null,
    val episode: Int? = null,
    val alternativeTitles: List<String> = emptyList(),
  )

  private data class CachedLoadResponse(val response: LoadResponse, val cachedAtMs: Long)

  // load() is the expensive half of the walk and is hit again for every episode of the same show,
  // so resolved LoadResponses are cached briefly and bounded in size.
  private val loadCache = ConcurrentHashMap<String, CachedLoadResponse>()
  private const val MAX_LOAD_CACHE_SIZE = 64
  private const val LOAD_CACHE_TTL_MS = 5 * 60 * 1000L

  private fun loadCacheKey(providerName: String, url: String): String = providerName + "\u0000" + url

  fun invalidateLoadCacheFor(providerName: String) {
    val prefix = providerName + "\u0000"
    loadCache.keys.removeIf { it.startsWith(prefix) }
  }

  fun clearLoadCache() {
    loadCache.clear()
  }

  private fun getCachedLoad(key: String): LoadResponse? {
    val entry = loadCache[key] ?: return null
    if (System.currentTimeMillis() - entry.cachedAtMs > LOAD_CACHE_TTL_MS) {
      loadCache.remove(key, entry)
      return null
    }
    return entry.response
  }

  private fun putCachedLoad(key: String, response: LoadResponse) {
    if (loadCache.size >= MAX_LOAD_CACHE_SIZE) {
      loadCache.keys.firstOrNull()?.let { loadCache.remove(it) }
    }
    loadCache[key] = CachedLoadResponse(response, System.currentTimeMillis())
  }


  suspend fun streams(
    providers: List<MainAPI>,
    request: StreamRequest,
    onProviderResults: suspend (List<AddonStream>) -> Unit = {},
  ): List<AddonStream> {
    val wanted = wantedTypes(request.type)
    // An adult provider the viewer allowed in Extensions must be able to answer stream requests;
    // the content filter would otherwise drop it here even after its switch is on.
    val usable = providers.filter { provider -> (allowAdultCollections || !AdultContentFilter.isBlocked(provider.name, provider.mainUrl, provider.javaClass.name)) && provider.supportedTypes.any { it in wanted } }
    if (usable.isEmpty()) return emptyList()
    Log.i(TAG, "Resolving '${request.title}' (${request.type}) across ${usable.size} CloudStream provider(s)")
    InAppLogger.info("Plugins/Bridge", "Resolving '${request.title}' (${request.type}) across ${usable.size} CloudStream provider(s)")
    return supervisorScope {
      val gate = Semaphore(MAX_PARALLEL_PROVIDERS)
      usable.map { provider ->
        async(Dispatchers.IO) {
          gate.withPermit {
            val streams = runCatching { withTimeout(PROVIDER_TIMEOUT_MS) { streamsFrom(provider, request) } }
              .onFailure {
                Log.w(TAG, "${provider.name} failed for '${request.title}'", it)
                InAppLogger.warn("Plugins/Bridge", "${provider.name} failed for '${request.title}'" + " — " + it?.javaClass?.simpleName)
              }
              .getOrDefault(emptyList())
            if (streams.isNotEmpty()) onProviderResults(streams)
            streams
          }
        }
      }.awaitAll().flatten()
    }
  }

  private data class CollectedMedia(
    val links: List<ExtractorLink>,
    val subtitles: List<StreamSubtitleTrack>,
  )

  private suspend fun streamsFrom(provider: MainAPI, request: StreamRequest): List<AddonStream> {
    val wanted = wantedTypes(request.type)
    val rawTitles = (listOf(request.title) + request.alternativeTitles)
      .flatMap(::expandQueryVariants)
      .map { it.trim() }
      .filter { it.isNotBlank() }
      .distinct()
    val acceptedTitles = rawTitles
      .map(::normalizeTitle)
      .filter { it.isNotBlank() }
      .toSet()
    val acceptedStripped = acceptedTitles
      .map(::stripScraperNoise)
      .filter { it.isNotBlank() }
      .toSet()
    val seen = LinkedHashMap<String, SearchResponse>()
    for (query in rawTitles) {
      val hits = search(provider, query)
      hits.forEach { seen.putIfAbsent(it.url, it) }
      val hasStrongCandidate = seen.values.any {
        (it.type == null || it.type in wanted) &&
          matchTitleTier(acceptedTitles, acceptedStripped, it.name.orEmpty()) >= 2
      }
      if (hasStrongCandidate) break
    }
    if (seen.isEmpty()) {
      InAppLogger.debug("Plugins/Bridge", "${provider.name}: 0 search hits for '${request.title}'")
      return emptyList()
    }

    val matched = seen.values
      .mapNotNull { row ->
        val tier = matchTitleTier(acceptedTitles, acceptedStripped, row.name.orEmpty())
        if (tier <= 0) return@mapNotNull null
        val typeOk = row.type == null || row.type == TvType.Others || row.type in wanted
        Triple(row, typeOk, tier)
      }
    // Prefer matching media type first, while falling back to exact/clean title hits when a scraper
    // mis-tags TvType (common across movie/anime/series scrapers).
    val typed = matched.filter { it.second }
    val ranked = (if (typed.isNotEmpty()) typed else matched.filter { it.third >= 2 })
      .sortedWith(compareByDescending<Triple<SearchResponse, Boolean, Int>> { it.second }.thenByDescending { it.third })
      .map { it.first }
      .take(MAX_CANDIDATES_PER_PROVIDER)

    if (ranked.isEmpty()) {
      InAppLogger.debug("Plugins/Bridge", "${provider.name}: ${seen.size} hit(s) for '${request.title}', none matched title")
      return emptyList()
    }

    for (candidate in ranked) {
      val cacheKey = loadCacheKey(provider.name, candidate.url)
      val detail = getCachedLoad(cacheKey) ?: runCatching {
        provider.load(candidate.url)
      }.onFailure {
        if (it is CancellationException) throw it
      }.getOrNull()?.also {
        putCachedLoad(cacheKey, it)
      } ?: continue
      // Revalidate after load because a plausible search row can lead to a different title.
      if (matchTitleTier(acceptedTitles, acceptedStripped, detail.name) <= 0) {
        InAppLogger.debug("Plugins/Bridge", "${provider.name}: skipped loaded '${detail.name}' for '${request.title}'")
        continue
      }
      // Missing years remain usable and +/-1 year covers theatrical vs OTT release date drift.
      val detailYear = detail.year
      if (request.year != null && detailYear != null && kotlin.math.abs(detailYear - request.year) > 1) {
        InAppLogger.debug("Plugins/Bridge", "${provider.name}: skipped '${detail.name}' ($detailYear != ${request.year})")
        continue
      }
      val data = playbackData(detail, request) ?: continue
      val collected = collectLinks(provider, data)
      if (collected.links.isNotEmpty()) {
        InAppLogger.info("Plugins/Bridge", "${provider.name}: ${collected.links.size} link(s) for '${detail.name}'")
        return collected.links.map { toAddonStream(provider, it, collected.subtitles) }
      }
    }
    InAppLogger.debug("Plugins/Bridge", "${provider.name}: 0 playable links for '${request.title}'")
    return emptyList()
  }

  /**
   * Runs a provider's search.
   *
   * `MainAPI` exposes two search entry points and only one of them is safe to call blind: the
   * single-argument `search(query)` is abstract in all but name — its default body is `TODO()` and
   * throws `NotImplementedError` — whereas the paged `search(query, page)` defaults to delegating
   * to it. Calling the paged overload therefore works for providers that implement either one,
   * while calling the other throws for every provider that only overrode the paged version.
   */
  private suspend fun search(provider: MainAPI, query: String): List<SearchResponse> {
    runCatching { provider.search(query, 1)?.items }
      .onFailure { if (it is CancellationException) throw it }
      .getOrNull()
      ?.takeIf { it.isNotEmpty() }
      ?.let { return it }
    return runCatching { provider.search(query) }
      .onFailure {
        if (it is CancellationException) throw it
        Log.w(TAG, "${provider.name} search('$query') failed", it)
        InAppLogger.warn("Plugins/Bridge", "${provider.name} search('$query') failed" + " — " + it?.javaClass?.simpleName)
      }
      .getOrNull()
      .orEmpty()
  }

  /** The provider-specific opaque string that [MainAPI.loadLinks] wants for this exact request. */
  private fun playbackData(detail: LoadResponse, request: StreamRequest): String? = when (detail) {
    is MovieLoadResponse -> detail.dataUrl
    is LiveStreamLoadResponse -> detail.dataUrl
    is TvSeriesLoadResponse -> matchEpisode(detail.episodes, request)?.data
      ?: detail.episodes.singleOrNull()?.takeIf { request.season == null && request.episode == null }?.data
    is AnimeLoadResponse -> {
      val episodes = detail.episodes[DubStatus.Subbed]?.takeIf { it.isNotEmpty() }
        ?: detail.episodes[DubStatus.Dubbed]?.takeIf { it.isNotEmpty() }
        ?: detail.episodes.values.firstOrNull { it.isNotEmpty() }
      matchEpisode(episodes.orEmpty(), request)?.data
    }
    else -> null
  }?.takeIf { it.isNotBlank() }

  /**
   * A series link is accepted only for the requested season and episode. When every episode omits
   * a season number and season 1 is requested, single-season matching still resolves by episode.
   */
  private fun matchEpisode(episodes: List<Episode>, request: StreamRequest): Episode? {
    if (episodes.isEmpty()) return null
    val season = request.season
    // No episode asked for is no episode matched: falling back to the first episode would
    // silently play S1E1 for a series the viewer never picked an episode of.
    val number = request.episode ?: return null
    episodes.firstOrNull { cloudStreamEpisodeMatches(season, number, it.season, it.episode) }?.let { return it }
    if ((season == null || season == 1) && episodes.all { it.season == null || it.season == 0 }) {
      return episodes.firstOrNull { it.episode == number }
    }
    return null
  }

  private suspend fun collectLinks(provider: MainAPI, data: String): CollectedMedia {
    val links = java.util.Collections.synchronizedList(mutableListOf<ExtractorLink>())
    val subtitles = java.util.Collections.synchronizedList(mutableListOf<SubtitleFile>())
    runCatching {
      provider.loadLinks(
        data,
        false,
        { sub ->
          if (sub.url.isNotBlank()) subtitles.add(sub)
        },
      ) { link ->
        links.add(link)
      }
    }.onFailure {
      if (it is CancellationException) throw it
      Log.w(TAG, "${provider.name} loadLinks failed", it)
      InAppLogger.warn("Plugins/Bridge", "${provider.name} loadLinks failed" + " — " + it?.javaClass?.simpleName)
    }
    val subTracks = subtitles.toList()
      .filter { it.url.isNotBlank() }
      .distinctBy { it.url.trimEnd('/').lowercase() }
      .map { StreamSubtitleTrack(lang = it.lang.ifBlank { "und" }, url = it.url, label = it.lang.takeIf { l -> l.isNotBlank() }) }
    return CollectedMedia(links = links.toList().distinctBy { it.url }, subtitles = subTracks)
  }

  private fun toAddonStream(
    provider: MainAPI,
    link: ExtractorLink,
    subtitles: List<StreamSubtitleTrack> = emptyList(),
  ): AddonStream {
    val magnet = link.type == ExtractorLinkType.MAGNET || link.type == ExtractorLinkType.TORRENT ||
      link.url.startsWith("magnet:", ignoreCase = true)
    val infoHash = if (magnet) INFO_HASH.find(link.url)?.groupValues?.getOrNull(1) else null
    val allHeaders = runCatching { link.getAllHeaders() }.getOrNull().orEmpty()
    val headers = buildMap {
      putAll(allHeaders)
      putAll(link.headers)
      link.referer.takeIf { it.isNotBlank() && keys.none { key -> key.equals("referer", true) } }?.let { put("Referer", it) }
    }
    val clearKeys = clearKeysOf(link)
    return AddonStream(
      addonId = cloudStreamAddonId(provider),
      addonName = provider.name,
      name = link.name.ifBlank { provider.name },
      title = link.name.ifBlank { provider.name },
      description = null,
      url = link.url.takeIf { !magnet || infoHash == null },
      infoHash = infoHash,
      fileIdx = null,
      // The link's own name is the only filename the provider offers; kept only when it reads
      // as a video file, so pickBestLink can exact-match it in an episode pack instead of
      // falling back to the largest video.
      filename = videoFilenameOrNull(link.name),
      quality = qualityLabel(link.quality),
      size = null,
      cachedBy = emptyList(),
      requestHeaders = headers,
      drmLicenseType = clearKeys?.let { "clearkey" },
      drmClearKeys = clearKeys.orEmpty(),
      subtitles = subtitles,
      source = link.source.takeIf { it.isNotBlank() && !it.equals(provider.name, true) },
    )
  }
  /**
   * The key-id -> key pair a [DrmExtractorLink] carries for ClearKey content, as lowercase hex (the
   * form the player takes, shared with M3U `#KODIPROP` keys). CloudStream's own player hands these
   * straight to a JSON Web Key Set, so they are normally base64url; some providers send hex instead.
   * Links that need a license server (Widevine, PlayReady) have no usable key here and yield null.
   */
  private fun clearKeysOf(link: ExtractorLink): Map<String, String>? {
    if (link !is DrmExtractorLink) return null
    val kid = link.kid?.let(::drmBytesAsHex)
    val key = link.key?.let(::drmBytesAsHex)
    if (kid == null || key == null) {
      Log.w(TAG, "${link.source} DRM link has no usable ClearKey pair (licenseUrl=${!link.licenseUrl.isNullOrBlank()}); it will not decrypt")
      InAppLogger.warn("Plugins/Bridge", "${link.source} DRM link has no usable ClearKey pair; it will not decrypt")
      return null
    }
    Log.i(TAG, "${link.source} DRM link carries a ClearKey pair for key id $kid")
    InAppLogger.info("Plugins/Bridge", "${link.source} DRM link carries a ClearKey pair for key id $kid")
    return mapOf(kid to key)
  }

  private fun drmBytesAsHex(value: String): String? {
    val clean = value.trim().removePrefix("0x")
    if (clean.isEmpty()) return null
    // Hex may come UUID-style with dashes; '-' is also a base64url digit, so strip it only here.
    val hex = clean.replace("-", "")
    if (hex.length % 2 == 0 && hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return hex.lowercase()
    val bytes = runCatching {
      android.util.Base64.decode(clean.replace('+', '-').replace('/', '_'), android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP)
    }.getOrNull() ?: return null
    return bytes.takeIf { it.isNotEmpty() }?.joinToString("") { "%02x".format(it) }
  }

  // --- A provider's own catalogue: its main page, its titles, and their streams ----------------
  //
  // CloudStream providers are full catalogues as well as scrapers. Each can declare a main page — a
  // list of named rows ("Trending", "Latest", a studio, a live-events list) — which is what the
  // CloudStream app puts on its Home screen for that provider. StreamDek offers those rows as Home
  // rows, and a title opened from one is resolved through the provider that listed it.

  /** One row a provider's main page offers, as the provider declares it. */
  data class MainPageRow(val provider: MainAPI, val index: Int, val page: MainPageData)

  fun mainPageRows(provider: MainAPI): List<MainPageRow> = runCatching {
    if (!provider.hasMainPage || (!allowAdultCollections && AdultContentFilter.isBlocked(provider.name, provider.mainUrl, provider.javaClass.name))) emptyList() else provider.mainPage.mapIndexed { index, page -> MainPageRow(provider, index, page) }
  }.onFailure {
    Log.w(TAG, "${provider.name} main page could not be listed", it)
    InAppLogger.warn("Plugins/Bridge", "${provider.name} main page could not be listed" + " — " + it?.javaClass?.simpleName)
  }.getOrDefault(emptyList())

  /** The titles one main-page row holds, as StreamDek cards. */
  suspend fun mainPageItems(provider: MainAPI, page: MainPageData, pageNumber: Int = 1): List<MediaItem> {
    val response = withTimeout(MAIN_PAGE_TIMEOUT_MS) {
      provider.getMainPage(pageNumber, MainPageRequest(page.name, page.data, page.horizontalImages))
    } ?: return emptyList()
    // A request normally answers with one list named after it. A provider that answers with its
    // whole page at once still has its named list picked out when there is one.
    val lists = response.items
    val chosen = lists.firstOrNull { it.name.equals(page.name, ignoreCase = true) }?.let(::listOf) ?: lists
    // A provider says its row's pictures are wide on the request or on the list it answers with; either
    // way its cards are drawn landscape, as the provider designed them, on Home and in the Media Hub.
    return chosen.filterNot { !allowAdultCollections && AdultContentFilter.isBlockedCategory(it.name) }
      .flatMap { list -> list.list.map { it to (page.horizontalImages || list.isHorizontalImages) } }
      .filterNot { (it, _) -> !allowAdultCollections && (AdultContentFilter.isBlockedItem(title = it.name) || AdultContentFilter.isBlocked(it.url, provider.name, provider.mainUrl)) }
      .distinctBy { it.first.url }
      .map { (result, wide) -> toMediaItem(provider, result, horizontalImages = wide) }
      // What a provider without search of its own can still be searched against; see PluginCatalogSearch.
      .also { PluginCatalogSearch.index(provider.name, it) }
  }

  suspend fun hubSearch(provider: MainAPI, query: String, pageNumber: Int = 1): List<MediaItem> = withTimeout(MAIN_PAGE_TIMEOUT_MS) {
    provider.search(query, pageNumber)?.items.orEmpty().filterNot { !allowAdultCollections && (AdultContentFilter.isBlockedItem(title = it.name) || AdultContentFilter.isBlocked(it.url, provider.name, provider.mainUrl)) }.map { toMediaItem(provider, it) }
  }

  fun toMediaItem(provider: MainAPI, result: SearchResponse, horizontalImages: Boolean = false): MediaItem {
    val year = when (result) {
      is MovieSearchResponse -> result.year
      is TvSeriesSearchResponse -> result.year
      is AnimeSearchResponse -> result.year
      else -> null
    }
    return MediaItem(
      id = cloudStreamMediaId(provider.name, result.url),
      type = streamDekType(result.type),
      title = result.name,
      year = year?.toString(),
      poster = result.posterUrl,
      backdrop = null,
      rating = null,
      description = "",
      posterShape = if (horizontalImages) PosterShape.Landscape else null,
    )
  }

  /**
   * Movie or series, in StreamDek's terms. Anything that plays as one item — a film, a live event,
   * a video — is a "movie", so its detail page offers sources straight away instead of asking for an
   * episode it does not have.
   */
  private fun streamDekType(type: TvType?): String = when (type) {
    TvType.TvSeries, TvType.Cartoon, TvType.Anime, TvType.OVA, TvType.AsianDrama, TvType.Podcast, TvType.AudioBook -> "tv"
    else -> "movie"
  }

  /**
   * Whether a title plays as a live channel: the provider described it as live, or - when there is
   * no description to go on - the provider serves nothing but live channels.
   */
  fun isLive(provider: MainAPI, detail: LoadResponse?): Boolean {
    if (detail != null && (detail is LiveStreamLoadResponse || detail.type == TvType.Live)) return true
    return isLiveSource(provider.name) && (detail == null || seriesEpisodes(detail).isEmpty())
  }

  /**
   * Whether a provider serves live channels, by its own declaration or its plugin's.
   *
   * A provider's own types are not always enough. CNCVerse's Sportzx lists its channel groups -
   * Music among them - through a provider that calls every entry a movie while declaring films,
   * series and live together; the plugin as published in its repository says Live and nothing else.
   * Either declaration counts.
   */
  fun isLiveSource(providerName: String): Boolean = liveSourceNames().contains(providerName)

  /** Row-id sources ([cloudStreamRowSourceId]) of the providers [isLiveSource] answers true for. */
  fun liveRowSources(): Set<String> = liveSources().second

  private class LiveSourceCache(val state: CsPluginState, val generation: Int, val names: Set<String>, val rowSources: Set<String>)
  @Volatile private var liveSourceCache: LiveSourceCache? = null

  private fun liveSourceNames(): Set<String> = liveSources().first

  private fun liveSources(): Pair<Set<String>, Set<String>> {
    val cloudStream = cloudStreamLiveSources()
    // SkyStream sources declare their types in the plugin manifest, which is all there is to go on.
    val skyStream = if (!SkyStreamPlugins.isInitialized) emptySet() else SkyStreamPlugins.manager.lastProviders
      .filter { provider -> provider.supportedTypes.let { types -> types.isNotEmpty() && types.all { it == TvType.Live } } }
      .mapTo(hashSetOf()) { it.name }
    if (skyStream.isEmpty()) return cloudStream
    return (cloudStream.first + skyStream) to (cloudStream.second + skyStream.map(::cloudStreamRowSourceId))
  }

  private fun cloudStreamLiveSources(): Pair<Set<String>, Set<String>> {
    if (!CloudStreamPlugins.isInitialized) return emptySet<String>() to emptySet()
    val state = CloudStreamPlugins.manager.state
    val generation = CloudStreamPluginLoader.generation
    // By identity: the manager replaces its state on every change, and this is asked per Home row.
    liveSourceCache?.takeIf { it.state === state && it.generation == generation }?.let { return it.names to it.rowSources }
    val liveOnlyPlugins = state.providers
      .filter { entry -> entry.tvTypes.isNotEmpty() && entry.tvTypes.all { it.equals(TvType.Live.name, ignoreCase = true) } }
      .mapNotNullTo(hashSetOf()) { it.installedFilePath }
    val names = CloudStreamPluginLoader.loadedPlugins().flatMap { plugin ->
      plugin.providers.filter { provider ->
        plugin.filePath in liveOnlyPlugins ||
          runCatching { provider.supportedTypes }.getOrDefault(emptySet()).let { types -> types.isNotEmpty() && types.all { it == TvType.Live } }
      }.map { it.name }
    }.toSet()
    val rowSources = names.mapTo(hashSetOf(), ::cloudStreamRowSourceId)
    liveSourceCache = LiveSourceCache(state, generation, names, rowSources)
    return names to rowSources
  }

  /** What a provider says about one of its own titles; shared with the stream walk's cache. */
  suspend fun loadItem(provider: MainAPI, url: String): LoadResponse? {
    val key = loadCacheKey(provider.name, url)
    getCachedLoad(key)?.let { return it }
    return withTimeout(PROVIDER_TIMEOUT_MS) { provider.load(url) }?.also { putCachedLoad(key, it) }
  }

  /**
   * A loaded title in the shape StreamDek's detail page builds a local catalogue entry from.
   *
   * @param episodeLabel names an episode the provider left unnamed, in the interface language.
   */
  fun toLocalMeta(id: String, detail: LoadResponse, episodeLabel: (Int) -> String): LocalAddonMeta {
    val episodes = seriesEpisodes(detail).mapIndexed { index, episode ->
      val season = episode.season ?: 1
      val number = episode.episode ?: (index + 1)
      EpisodeItem(
        id = "$id:$season:$number",
        episodeNumber = number,
        seasonNumber = season,
        name = episode.name?.takeIf { it.isNotBlank() } ?: episodeLabel(number),
        overview = episode.description.orEmpty(),
        still = episode.posterUrl,
        runtime = episode.runTime,
        airDate = episode.date?.let { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date(it)) },
      )
    }
    return LocalAddonMeta(
      id = id,
      imdbId = runCatching { detail.getImdbId() }.getOrNull()?.takeIf { it.isNotBlank() },
      type = if (episodes.isNotEmpty()) "tv" else "movie",
      title = detail.name,
      year = detail.year?.toString(),
      releaseDate = null,
      description = detail.plot.orEmpty(),
      poster = detail.posterUrl,
      backdrop = detail.backgroundPosterUrl,
      genres = detail.tags.orEmpty(),
      runtimeMinutes = null,
      cast = emptyList(),
      episodes = episodes,
    )
  }

  /** The TMDB id a provider recorded for a title, when it recorded one. */
  fun tmdbId(detail: LoadResponse): String? = runCatching { detail.getTMDbId() }.getOrNull()?.takeIf { it.isNotBlank() }

  private fun seriesEpisodes(detail: LoadResponse): List<Episode> = when (detail) {
    is TvSeriesLoadResponse -> detail.episodes
    is AnimeLoadResponse -> detail.episodes[DubStatus.Subbed]?.takeIf { it.isNotEmpty() }
      ?: detail.episodes[DubStatus.Dubbed]?.takeIf { it.isNotEmpty() }
      ?: detail.episodes.values.firstOrNull { it.isNotEmpty() }.orEmpty()
    else -> emptyList()
  }

  /**
   * Streams for a title from the provider that listed it, by the title's own link rather than by a
   * search for its name — so a title opened from a provider's row always offers that provider's
   * sources, whatever it happens to be called elsewhere.
   */
  suspend fun originStreams(provider: MainAPI, url: String, season: Int?, episode: Int?): List<AddonStream> {
    val detail = loadItem(provider, url) ?: return emptyList()
    val request = StreamRequest(
      title = detail.name,
      year = detail.year,
      type = if (season != null) "tv" else "movie",
      season = season,
      episode = episode,
    )
    val data = playbackData(detail, request) ?: return emptyList()
    val collected = collectLinks(provider, data)
    return collected.links.map { toAddonStream(provider, it, collected.subtitles) }
  }

  private const val MAIN_PAGE_TIMEOUT_MS = 20_000L

  private val INFO_HASH = Regex("btih:([a-zA-Z0-9]{32,40})", RegexOption.IGNORE_CASE)

  /**
   * A link name that reads as a video filename, for the debrid file match and the magnet display
   * name. Anything else — a quality label, a source label — stays null so it can never
   * mis-match a file in an episode pack.
   */
  private fun videoFilenameOrNull(name: String): String? {
    val clean = name.trim()
    if (clean.isBlank()) return null
    val lower = clean.lowercase()
    return clean.takeIf { VIDEO_FILENAME_SUFFIXES.any { lower.endsWith(it) } }
  }

  private val VIDEO_FILENAME_SUFFIXES = listOf(".mkv", ".mp4", ".avi", ".mov", ".m4v", ".ts", ".wmv")

  private fun qualityLabel(quality: Int): String? = when {
    quality >= 2160 -> "4K"
    quality >= 1440 -> "1440p"
    quality >= 1080 -> "1080p"
    quality >= 720 -> "720p"
    quality >= 480 -> "480p"
    quality >= 360 -> "360p"
    quality >= 144 -> "${quality}p"
    else -> null
  }

  private fun wantedTypes(type: String): Set<TvType> = when (type.lowercase()) {
    "movie" -> setOf(TvType.Movie, TvType.AnimeMovie, TvType.Documentary, TvType.Others)
    "tv", "series", "show" -> setOf(TvType.TvSeries, TvType.Anime, TvType.OVA, TvType.AsianDrama, TvType.Cartoon, TvType.Documentary, TvType.Others)
    "live", "channel", "sport", "sports" -> setOf(TvType.Live, TvType.Others)
    else -> TvType.values().toSet()
  }

  internal fun normalizeTitle(value: String): String = value
    .lowercase()
    .replace(Regex("\\(\\d{4}\\)"), " ")
    .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
    .replace(Regex("\\b(the|a|an)\\b"), " ")
    .trim()
    .replace(Regex("\\s+"), " ")

  private val SCRAPER_NOISE_REGEX = Regex(
    "\\b(hindi|english|tamil|telugu|malayalam|kannada|bengali|punjabi|marathi|gujarati|urdu|korean|japanese|chinese|" +
      "dual|multi|audio|dubbed|dub|subbed|sub|esub|msub|hdrip|webrip|web|dl|bluray|brrip|bdrip|dvdrip|camrip|hdcam|predvd|" +
      "4k|uhd|fhd|hd|2160p|1440p|1080p|720p|480p|360p|hevc|x264|x265|10bit|aac|dd5|atmos|full|movie|film|complete|uncut|" +
      "extended|remastered|season\\s*\\d+|s\\d{1,2}(?:e\\d{1,2})?|ep\\s*\\d+)\\b",
  )

  private fun expandQueryVariants(title: String): List<String> {
    val clean = title.trim()
    if (clean.isBlank()) return emptyList()
    return buildList {
      add(clean)
      if (":" in clean) {
        clean.substringBefore(":").trim().takeIf { it.length >= 3 }?.let(this::add)
      }
      if (" - " in clean) {
        clean.substringBefore(" - ").trim().takeIf { it.length >= 3 }?.let(this::add)
      }
      if ("&" in clean) {
        add(clean.replace("&", "and"))
      }
    }.distinct()
  }

  private fun stripScraperNoise(normalized: String): String = normalized
    .replace(Regex("\\b(19|20)\\d{2}\\b"), " ")
    .replace(SCRAPER_NOISE_REGEX, " ")
    .trim()
    .replace(Regex("\\s+"), " ")

  private fun matchTitleTier(
    acceptedNormalized: Set<String>,
    acceptedStripped: Set<String>,
    candidateRaw: String,
  ): Int {
    val norm = normalizeTitle(candidateRaw)
    if (norm.isBlank()) return 0
    if (norm in acceptedNormalized) return 3
    val stripped = stripScraperNoise(norm)
    if (stripped.isNotBlank() && (stripped in acceptedStripped || stripped in acceptedNormalized)) return 2
    // Word-boundary subtitle prefix match: "Pushpa 2" matches "Pushpa 2: The Rule",
    // while "Reacher" never matches "Preacher".
    if (stripped.isNotBlank()) {
      for (target in acceptedStripped) {
        val shorter = if (stripped.length <= target.length) stripped else target
        val longer = if (stripped.length <= target.length) target else stripped
        val longEnough = shorter.contains(' ')
        if (longEnough && longer.startsWith("$shorter ")) return 1
      }
    }
    return 0
  }
}

internal fun cloudStreamTitleMatches(wanted: String, candidate: String?): Boolean {
  val expected = CloudStreamProviderBridge.normalizeTitle(wanted)
  val actual = CloudStreamProviderBridge.normalizeTitle(candidate.orEmpty())
  return expected.isNotBlank() && expected == actual
}

internal fun cloudStreamEpisodeMatches(
  expectedSeason: Int?,
  expectedEpisode: Int,
  candidateSeason: Int?,
  candidateEpisode: Int?,
): Boolean = expectedSeason != null &&
  candidateSeason == expectedSeason &&
  candidateEpisode == expectedEpisode

/** Stable add-on id for a CloudStream provider, matching the "plugin:" style used elsewhere. */
internal fun cloudStreamAddonId(provider: MainAPI): String = "cloudstream:${provider.name}"

private const val CLOUDSTREAM_MEDIA_ID_PREFIX = "cs:"
private const val CLOUDSTREAM_MEDIA_ID_FLAGS = android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING

/**
 * The media id of a title from a CloudStream provider's own catalogue.
 *
 * Such a title has no catalogue id of its own — the provider and the link it gave are all that
 * identify it — so those two are the id, encoded so it is safe wherever media ids travel: keys,
 * saved preferences, navigation arguments.
 */
internal fun cloudStreamMediaId(providerName: String, url: String): String =
  CLOUDSTREAM_MEDIA_ID_PREFIX + android.util.Base64.encodeToString("$providerName\n$url".toByteArray(Charsets.UTF_8), CLOUDSTREAM_MEDIA_ID_FLAGS)

internal fun isCloudStreamMediaId(id: String): Boolean = id.startsWith(CLOUDSTREAM_MEDIA_ID_PREFIX)

/** The provider name and link a [cloudStreamMediaId] was made from, or null for any other id. */
internal fun decodeCloudStreamMediaId(id: String): Pair<String, String>? {
  if (!isCloudStreamMediaId(id)) return null
  val raw = runCatching {
    String(android.util.Base64.decode(id.removePrefix(CLOUDSTREAM_MEDIA_ID_PREFIX), CLOUDSTREAM_MEDIA_ID_FLAGS), Charsets.UTF_8)
  }.getOrNull() ?: return null
  val separator = raw.indexOf('\n')
  if (separator <= 0 || separator == raw.lastIndex) return null
  return raw.substring(0, separator) to raw.substring(separator + 1)
}
