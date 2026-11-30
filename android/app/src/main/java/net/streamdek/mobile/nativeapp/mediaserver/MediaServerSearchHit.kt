package net.streamdek.mobile.nativeapp.mediaserver

import net.streamdek.mobile.nativeapp.MediaItem

/**
 * One episode a media-server search matched, inside its series: which season and episode it is,
 * and the episode's own name, which is what the search answered on.
 */
data class MediaServerSearchEpisode(
  val seasonNumber: Int,
  val episodeNumber: Int,
  val title: String,
)

/**
 * One media-server search answer: a card, and the episode inside it when the match was an episode
 * rather than the title itself.
 *
 * Episodes arrive as their series' card - the series is what the viewer opens - so a series with
 * three matching episodes is three hits on one card, not one. [getKey] is what keeps them apart:
 * the series hit and each of its episode hits dedupe separately, and the same episode found on
 * two servers is still one hit.
 */
data class MediaServerSearchHit(
  val item: MediaItem,
  val episode: MediaServerSearchEpisode? = null,
) {
  fun getKey(): String =
    item.id + (episode?.let { ":s${it.seasonNumber}e${it.episodeNumber}" } ?: "")
}
