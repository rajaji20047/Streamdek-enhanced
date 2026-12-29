package net.streamdek.mobile.nativeapp

import android.content.Context

/**
 * The audio and subtitle tracks chosen for a title, remembered on this device.
 *
 * Official 2.2.12 keeps the choice per title: it survives a source change, the next episode,
 * and coming back days later. The track is identified the same way the player identifies it
 * across reloads — language plus title, not the engine's index — so a different source's
 * numbering does not lose it. A subtitle choice of "off" is remembered as its own answer.
 */
internal object TitleTrackMemory {
  private const val PREFS = "streamdek_title_tracks"
  const val SUBTITLES_OFF = "off"

  data class Remembered(
    val audioKey: String?,
    val subtitleKey: String?,
    val subtitleDelaySeconds: Float = 0f,
  )

  private fun key(mediaType: String, mediaId: String): String = "$mediaType:$mediaId"

  fun load(context: Context, mediaType: String, mediaId: String): Remembered {
    if (mediaId.isBlank()) return Remembered(null, null)
    val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
      .getString(key(mediaType, mediaId), null) ?: return Remembered(null, null)
    val parts = stored.split("\n", limit = 3)
    return Remembered(
      audioKey = parts.getOrNull(0)?.takeIf { it.isNotBlank() },
      subtitleKey = parts.getOrNull(1)?.takeIf { it.isNotBlank() },
      subtitleDelaySeconds = parts.getOrNull(2)?.toFloatOrNull() ?: 0f,
    )
  }

  /** Merges one side's choice into what is stored; a null side leaves that side untouched. */
  fun save(context: Context, mediaType: String, mediaId: String, audioKey: String?, subtitleKey: String?) {
    if (mediaId.isBlank() || (audioKey == null && subtitleKey == null)) return
    val current = load(context, mediaType, mediaId)
    val merged = Remembered(
      audioKey = audioKey ?: current.audioKey,
      subtitleKey = subtitleKey ?: current.subtitleKey,
      subtitleDelaySeconds = current.subtitleDelaySeconds,
    )
    write(context, mediaType, mediaId, merged)
  }

  fun saveSubtitleDelay(context: Context, mediaType: String, mediaId: String, delaySeconds: Float) {
    if (mediaId.isBlank()) return
    val current = load(context, mediaType, mediaId)
    write(context, mediaType, mediaId, current.copy(subtitleDelaySeconds = delaySeconds))
  }

  private fun write(context: Context, mediaType: String, mediaId: String, value: Remembered) {
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
      .putString(
        key(mediaType, mediaId),
        "${value.audioKey.orEmpty()}\n${value.subtitleKey.orEmpty()}\n${value.subtitleDelaySeconds}",
      )
      .apply()
  }
}
