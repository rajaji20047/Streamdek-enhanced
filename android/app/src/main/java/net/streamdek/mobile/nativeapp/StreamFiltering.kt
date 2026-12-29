package net.streamdek.mobile.nativeapp

/**
 * Stream filtering (official 2.2.11–2.2.14): which sources are eligible at all, and what Auto
 * prefers among the eligible ones.
 *
 * Eligibility is read from what a source says about itself — its release name, labels and size —
 * because that is all an add-on result carries. A source that does not state a resolution is
 * never hidden for it ("unlabeled included"), and a bitrate is only judged when it is reported
 * or can be estimated from size and runtime.
 */
internal data class StreamFilterSettings(
  /** The pause switch: off keeps every setting but stops applying them. */
  val enabled: Boolean = true,
  /** 0 = no limit. */
  val maxBitrateMbps: Int = 0,
  val hideUnknownBitrate: Boolean = false,
  /** Resolutions allowed through; unlabeled sources always pass. */
  val allowedResolutions: Set<Int> = setOf(720, 1080, 1440, 2160),
  /** Video format tags allowed through; a source carrying a disallowed tag is hidden. */
  val allowedVideoFormats: Set<String> = VIDEO_FORMATS.toSet(),
  val allowedAudioFormats: Set<String> = AUDIO_FORMATS.toSet(),
  /** Formats Auto gives priority among eligible sources. */
  val preferredFormats: Set<String> = emptySet(),
  /** Include releases flagged as possible title mismatches when choosing by hand. */
  val allowTitleMismatches: Boolean = false,
  /** Try a different eligible source if a provider rate-limits during resolution. */
  val switchOnRateLimit: Boolean = true,
) {
  fun encode(): String = listOf(
    if (enabled) "1" else "0",
    maxBitrateMbps.toString(),
    if (hideUnknownBitrate) "1" else "0",
    allowedResolutions.sorted().joinToString(","),
    allowedVideoFormats.sorted().joinToString(","),
    allowedAudioFormats.sorted().joinToString(","),
    preferredFormats.sorted().joinToString(","),
    if (allowTitleMismatches) "1" else "0",
    if (switchOnRateLimit) "1" else "0",
  ).joinToString(";")

  companion object {
    val DEFAULT = StreamFilterSettings()

    fun decode(raw: String?): StreamFilterSettings {
      if (raw.isNullOrBlank()) return DEFAULT
      val parts = raw.split(";")
      if (parts.size < 9) return DEFAULT
      fun bool(index: Int, fallback: Boolean) = parts.getOrNull(index)?.let { it == "1" } ?: fallback
      fun ints(index: Int, fallback: Set<Int>) =
        parts.getOrNull(index)?.split(",")?.mapNotNull { it.toIntOrNull() }?.toSet()?.takeIf { it.isNotEmpty() } ?: fallback
      fun strings(index: Int, fallback: Set<String>) =
        parts.getOrNull(index)?.split(",")?.filter { it.isNotBlank() }?.toSet() ?: fallback
      return StreamFilterSettings(
        enabled = bool(0, true),
        maxBitrateMbps = parts.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
        hideUnknownBitrate = bool(2, false),
        allowedResolutions = ints(3, DEFAULT.allowedResolutions),
        allowedVideoFormats = strings(4, DEFAULT.allowedVideoFormats),
        allowedAudioFormats = strings(5, DEFAULT.allowedAudioFormats),
        preferredFormats = strings(6, emptySet()),
        allowTitleMismatches = bool(7, false),
        switchOnRateLimit = bool(8, true),
      )
    }
  }
}

/** Every resolution the allow-list can name, highest first. */
internal val FILTER_RESOLUTIONS = listOf(4320, 2160, 1440, 1080, 720, 576, 480, 360)

internal val VIDEO_FORMATS = listOf("hevc", "av1", "dolbyVision", "dv5", "dv7", "hdr", "remux", "threeD", "aiUpscale")
internal val AUDIO_FORMATS = listOf("atmos", "truehd", "dts", "dtshd")

private fun streamFilterText(stream: AddonStream): String =
  listOfNotNull(stream.title, stream.name, stream.filename, stream.description, stream.quality)
    .joinToString(" ")
    .lowercase()

/** "up to 4K" is a provider's ceiling, not this release's resolution. */
private val UP_TO_PROMO = Regex("""up to\s+(?:8k|4k|2160p?|1440p?|1080p?|720p?)""")

/**
 * The resolution a source states, or null when it states none. The highest stated wins: a name
 * carrying both a source and an encode resolution ("2160p.WEB-DL.1080p" style) is the higher.
 */
internal fun streamResolution(stream: AddonStream): Int? {
  val text = UP_TO_PROMO.replace(streamFilterText(stream), " ")
  return when {
    "4320" in text || "8k" in text -> 4320
    "2160" in text || "4k" in text || "uhd" in text -> 2160
    "1440" in text -> 1440
    "1080" in text || "fhd" in text -> 1080
    "720" in text -> 720
    "576" in text -> 576
    "480" in text -> 480
    "360" in text -> 360
    else -> null
  }
}

private val BITRATE_PATTERN = Regex("""([\d.]+)\s*mbps""")

/**
 * A source's average bitrate in Mbps: reported when the release states one, otherwise estimated
 * from file size over runtime. Null when neither is known.
 */
internal fun streamBitrateMbps(stream: AddonStream, runtimeMinutes: Int?): Double? {
  val text = streamFilterText(stream)
  BITRATE_PATTERN.find(text)?.groupValues?.get(1)?.toDoubleOrNull()?.takeIf { it > 0 }?.let { return it }
  val sizeGiB = streamSizeGiB(stream) ?: return null
  val runtime = runtimeMinutes?.takeIf { it > 0 } ?: return null
  return sizeGiB * 8192.0 / (runtime * 60.0)
}

/** The format tags a source carries, from its release text. */
internal fun streamFormats(stream: AddonStream): Set<String> {
  val text = streamFilterText(stream)
  val formats = mutableSetOf<String>()
  if ("hevc" in text || "x265" in text || "h265" in text || "h.265" in text) formats += "hevc"
  if ("av1" in text) formats += "av1"
  val dolbyVision = "dolby vision" in text || "dovi" in text || Regex("""\bdv\b""").containsMatchIn(text)
  if (dolbyVision) {
    formats += "dolbyVision"
    if (Regex("""(?:dv|dovi|dolby vision)[ ._-]?p?5\b|profile[ ._-]?5""").containsMatchIn(text)) formats += "dv5"
    if (Regex("""(?:dv|dovi|dolby vision)[ ._-]?p?7\b|profile[ ._-]?7""").containsMatchIn(text)) formats += "dv7"
  }
  if ("hdr" in text || "hlg" in text) formats += "hdr"
  if ("remux" in text) formats += "remux"
  if (Regex("""\b3d\b""").containsMatchIn(text)) formats += "threeD"
  if ("ai upscale" in text || "ai-upscale" in text || "upscaled" in text) formats += "aiUpscale"
  if ("atmos" in text) formats += "atmos"
  if ("truehd" in text || "true-hd" in text) formats += "truehd"
  if ("dts-hd" in text || "dtshd" in text || "dts hd" in text) formats += "dtshd"
  else if ("dts" in text) formats += "dts"
  return formats
}

/**
 * Whether a source is eligible under [filters]. [showAllResolutionsOnce] is the one-off
 * override from the picker: it lifts only the resolution allow-list, nothing else.
 */
internal fun streamPassesFilters(
  stream: AddonStream,
  filters: StreamFilterSettings,
  runtimeMinutes: Int?,
  showAllResolutionsOnce: Boolean = false,
  expectedTitle: String? = null,
): Boolean {
  if (!filters.enabled) return true
  if (!filters.allowTitleMismatches && expectedTitle != null && streamTitleMismatches(stream, expectedTitle)) {
    return false
  }
  if (!showAllResolutionsOnce) {
    val resolution = streamResolution(stream)
    if (resolution != null && resolution !in filters.allowedResolutions) return false
  }
  if (filters.maxBitrateMbps > 0 || filters.hideUnknownBitrate) {
    val bitrate = streamBitrateMbps(stream, runtimeMinutes)
    if (bitrate == null) {
      if (filters.hideUnknownBitrate) return false
    } else if (filters.maxBitrateMbps > 0 && bitrate > filters.maxBitrateMbps) {
      return false
    }
  }
  val formats = streamFormats(stream)
  if (formats.any { it in VIDEO_FORMATS && it !in filters.allowedVideoFormats }) return false
  if (formats.any { it in AUDIO_FORMATS && it !in filters.allowedAudioFormats }) return false
  return true
}


/**
 * Whether a source plainly names a different title than the one open.
 *
 * Conservative on purpose: only when the open title has at least two significant words and
 * fewer than half of them appear anywhere in the source's own text. A source that names
 * nothing recognisable (a bare host label) is kept — absence of evidence is not a mismatch.
 */
internal fun streamTitleMismatches(stream: AddonStream, expectedTitle: String): Boolean {
  val stop = setOf("the", "a", "an", "of", "and", "in", "on", "to")
  val words = expectedTitle.lowercase()
    .split(Regex("[^\\p{L}\\p{N}]+"))
    .filter { it.length >= 3 && it !in stop }
    .distinct()
  if (words.size < 2) return false
  val text = listOfNotNull(stream.title, stream.name, stream.filename, stream.description)
    .joinToString(" ").lowercase()
  if (text.isBlank()) return false
  val present = words.count { it in text }
  return present * 2 < words.size
}
