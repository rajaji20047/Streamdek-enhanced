package net.streamdek.mobile.nativeapp

import android.net.Uri

/**
 * StreamDek deep links and share links.
 *
 * One canonical web address per title — `https://www.streamdek.net/watch/{type}/{id}` — which
 * the share button sends and the app opens. The same shapes work under the `streamdek://`
 * scheme for links that never leave the device:
 *
 * - `…/watch/movie/12345` and `…/watch/tv/678` open that title (never auto-play)
 * - `…/watch/movie/12345?season=1&episode=2` opens the series at that episode
 * - `…/search?q=title` opens search with the query run
 * - `…/collection?data=…` carries an imported collection (see Collections)
 *
 * Parsing is strict about the host and shape: anything else falls through to the existing
 * add-on/setup link handling rather than being guessed at.
 */
sealed interface StreamDekDeepLink {
  data class Title(val type: String, val id: String, val season: Int? = null, val episode: Int? = null) :
    StreamDekDeepLink

  data class Search(val query: String) : StreamDekDeepLink

  data class CollectionImport(val data: String) : StreamDekDeepLink
}

fun streamDekShareUrl(type: String, id: String): String {
  val normalizedType = when (type.lowercase()) {
    "series", "tv", "show" -> "tv"
    else -> "movie"
  }
  return "https://www.streamdek.net/watch/$normalizedType/${Uri.encode(id)}"
}

fun parseStreamDekDeepLink(link: String): StreamDekDeepLink? {
  val uri = runCatching { Uri.parse(link.trim()) }.getOrNull() ?: return null
  val scheme = uri.scheme?.lowercase() ?: return null
  val segments = uri.pathSegments.orEmpty().map { it.trim() }.filter { it.isNotEmpty() }
  val host = uri.host?.lowercase().orEmpty()
  val parts = when {
    scheme == "streamdek" -> listOf(host) + segments
    (scheme == "https" || scheme == "http") && (host == "www.streamdek.net" || host == "streamdek.net") -> segments
    else -> return null
  }
  if (parts.isEmpty()) return null
  return when (parts[0].lowercase()) {
    "watch", "title" -> {
      if (parts.size < 3) return null
      val type = when (parts[1].lowercase()) {
        "movie" -> "movie"
        "tv", "series", "show" -> "tv"
        else -> return null
      }
      val id = parts[2].takeIf { it.isNotBlank() } ?: return null
      StreamDekDeepLink.Title(
        type = type,
        id = id,
        season = uri.getQueryParameter("season")?.toIntOrNull()?.takeIf { it >= 0 },
        episode = uri.getQueryParameter("episode")?.toIntOrNull()?.takeIf { it >= 0 },
      )
    }
    "search" -> {
      val query = uri.getQueryParameter("q")?.trim()?.takeIf { it.isNotBlank() }
        ?: parts.getOrNull(1)?.takeIf { it.isNotBlank() }
        ?: return null
      StreamDekDeepLink.Search(query)
    }
    "collection" -> {
      val data = uri.getQueryParameter("data")?.takeIf { it.isNotBlank() } ?: return null
      StreamDekDeepLink.CollectionImport(data)
    }
    else -> null
  }
}
