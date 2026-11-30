package net.streamdek.mobile.nativeapp

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull
import net.streamdek.mobile.nativeapp.mediaserver.MediaServerEpisode
import net.streamdek.mobile.nativeapp.mediaserver.MediaServerIdentities
import net.streamdek.mobile.nativeapp.mediaserver.MediaServerReference

data class MediaServerSourceTarget(
  val type: String,
  val id: String,
  val tmdbId: String?,
)

/** The ids a title is known by. Either may be missing; with neither, nothing is matched. */
internal data class TitleIds(val tmdbId: Int?, val imdbId: String?) {
  val isEmpty: Boolean get() = tmdbId == null && imdbId == null

  companion object {
    private val imdbPattern = Regex("tt\\d{5,12}", RegexOption.IGNORE_CASE)

    /**
     * A catalogue title's ids: StreamDek keeps a TMDB title under its TMDB number (bare or as
     * `tmdb:123`), and the IMDb id comes from the detail when known or from an IMDb-keyed id.
     */
    fun ofCatalogue(id: String, imdbId: String?): TitleIds {
      val tmdb = id.removePrefix("tmdb:").toIntOrNull()?.takeIf { it > 0 }
      val imdb = (imdbId ?: id).let { imdbPattern.find(it)?.value?.lowercase() }
      return TitleIds(tmdb, imdb)
    }
  }
}

/** Whether a server title is the catalogue title: same kind, and at least one id in common. */
internal fun isSameServerTitle(wantedType: String, wanted: TitleIds, candidateType: String, candidate: TitleIds?): Boolean {
  if (candidate == null || wanted.isEmpty) return false
  if (normalizedMediaType(wantedType) != normalizedMediaType(candidateType)) return false
  if (wanted.tmdbId != null && wanted.tmdbId == candidate.tmdbId) return true
  return wanted.imdbId != null && candidate.imdbId != null && wanted.imdbId.equals(candidate.imdbId, ignoreCase = true)
}

/** One server's copy of a catalogue title, and the episode wanted from it when it is a series. */
internal data class MediaServerSourceMatch(val ref: MediaServerReference, val episode: MediaServerEpisode?)

/**
 * Finds a catalogue title's copies on the connected servers.
 *
 * Results are remembered for a few minutes per title, so choosing another episode, reopening the
 * page or refreshing sources asks the servers nothing new. An unreachable server times out on its
 * own without holding up the others, and it is never what the add-ons wait on.
 */
internal object MediaServerSourceFinder {
  private const val TTL_MS = 10L * 60L * 1000L
  private const val SEARCH_LIMIT = 20
  private const val SEARCH_TIMEOUT_MS = 8_000L

  private class Entry(val refs: List<MediaServerReference>, val storedAt: Long)

  private val cache = java.util.concurrent.ConcurrentHashMap<String, Entry>()

  fun clear() = cache.clear()

  suspend fun find(
    providers: List<net.streamdek.mobile.nativeapp.mediaserver.MediaServerProvider>,
    type: String,
    title: String,
    ids: TitleIds,
  ): List<MediaServerReference> {
    if (ids.isEmpty || title.isBlank() || providers.isEmpty()) return emptyList()
    val key = "${normalizedMediaType(type)}|${ids.tmdbId}|${ids.imdbId}|${providers.joinToString(",") { it.id }}"
    cache[key]?.takeIf { System.currentTimeMillis() - it.storedAt < TTL_MS }?.let { return it.refs }
    val found = supervisorScope {
      providers.map { provider ->
        async {
          withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
            runCatching { provider.search(title, SEARCH_LIMIT) }.getOrNull().orEmpty()
              // The finder only needs the card: an episode hit is its series, found by id.
              .map { it.item }
              .filter { item ->
                val known = MediaServerIdentities.of(item.id)?.let { TitleIds(it.tmdbId, it.imdbId?.lowercase()) }
                isSameServerTitle(type, ids, item.type, known)
              }
              .mapNotNull { MediaServerReference.decode(it.id) }
          }.orEmpty()
        }
      }.awaitAll().flatten().distinct()
    }
    if (cache.size > 400) cache.clear()
    cache[key] = Entry(found, System.currentTimeMillis())
    return found
  }
}

/**
 * Matching and stream merging for personal media servers (Plex, Jellyfin, Emby)
 * when "Include Other Sources" is enabled.
 */
internal fun canStreamMediaItem(
  ref: MediaServerReference,
  allowOtherSources: Boolean,
  stream: AddonStream,
): Boolean {
  if (stream.addonId == ref.sourceId) return true
  return allowOtherSources && MediaServerReference.providerOfSource(stream.addonId) == null
}

internal fun mediaServerSourceTarget(
  type: String,
  ids: MediaServerIdentities.Ids?,
  episode: EpisodeItem?,
): MediaServerSourceTarget? {
  var imdbId = ids?.imdbId?.takeIf { Regex("tt\\d+", RegexOption.IGNORE_CASE).matches(it) }
  val tmdbId = ids?.tmdbId?.takeIf { it > 0 }?.let { "tmdb:$it" }
  if (imdbId == null) {
    imdbId = tmdbId ?: return null
  }
  val normalizedType = normalizedMediaType(type)
  if (normalizedType == "movie") {
    return MediaServerSourceTarget("movie", imdbId, tmdbId ?: imdbId)
  }
  if (normalizedType != "tv" || episode == null) {
    return null
  }
  val targetId = "$imdbId:${episode.seasonNumber}:${episode.episodeNumber}"
  return MediaServerSourceTarget("series", targetId, tmdbId ?: imdbId)
}

internal fun mergeMediaServerStreams(
  origin: List<AddonStream>,
  external: List<AddonStream>,
): List<AddonStream> {
  val nonMediaServerExternal = external.filter { MediaServerReference.providerOfSource(it.addonId) == null }
  val combined = origin + nonMediaServerExternal
  val seen = HashSet<String>()
  val result = ArrayList<AddonStream>(combined.size)
  for (stream in combined) {
    val key = stream.url?.trim()?.lowercase()?.takeIf { it.isNotBlank() }?.let { "url:$it" }
      ?: stream.infoHash?.trim()?.lowercase()?.takeIf { it.isNotBlank() }?.let { "torrent:$it:${stream.fileIdx ?: -1}:${stream.filename.orEmpty().trim().lowercase()}" }
      ?: listOf(stream.addonId, stream.bingeGroup.orEmpty(), stream.filename.orEmpty(), stream.name.orEmpty(), stream.title.orEmpty()).joinToString("|") { it.trim().lowercase() }
    if (seen.add(key)) {
      result.add(stream)
    }
  }
  return result
}
