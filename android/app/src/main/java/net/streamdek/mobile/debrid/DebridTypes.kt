package net.streamdek.mobile.debrid

/**
 * On-device premium service (debrid) support.
 *
 * These are ports of StreamDek's server-side providers, and the contract is deliberately identical
 * — same call sequence, same status mapping, same failure codes — so the two paths behave the same
 * and either can serve a given account. What differs is who makes the request: with "stream
 * directly" set, the phone talks to Real-Debrid or TorBox itself, using a key held on the device,
 * so the provider sees the viewer's own address rather than one shared server one.
 */

/** One file inside a torrent held by a provider. */
data class DebridTorrentFile(val id: String, val name: String, val size: Long)

enum class DebridTorrentStatus { Cached, Downloading, Queued, Error }

data class DebridTorrentInfo(
  val id: String,
  val hash: String,
  val name: String,
  val status: DebridTorrentStatus,
  val progress: Int,
  val files: List<DebridTorrentFile>,
)

data class DebridStreamLink(
  val url: String,
  val filename: String,
  val filesize: Long,
  val mimeType: String? = null,
)

data class DebridValidation(val valid: Boolean, val username: String? = null, val premium: Boolean? = null)

/** One entry in a service's cloud: a folder to open, or a file ready to play/download. */
data class DebridCloudItem(
  val id: String,
  val name: String,
  val size: Long = 0L,
  val isFolder: Boolean = false,
  val status: DebridTorrentStatus = DebridTorrentStatus.Cached,
  val progress: Int = 100,
  /** Epoch millis when the service says it arrived, 0 when it does not say. */
  val addedAtMs: Long = 0L,
  /** Direct link when the listing already carries one; otherwise resolved on demand. */
  val link: String? = null,
)

/**
 * Why one provider could not serve a source.
 *
 * Mirrors the server's DebridFailure codes so the messages a viewer sees do not change with the
 * path that produced them.
 */
enum class DebridFailureCode {
  SubscriptionRequired,
  UnsupportedHost,
  AccessDenied,
  RateLimited,
  Timeout,
  UpstreamError,
  NotConfigured,
  /** Accepted the magnet and is fetching it, just not inside the window we wait. Not a fault. */
  Downloading,
  Unknown,
}

data class DebridFailure(val provider: String, val code: DebridFailureCode, val message: String)

/**
 * The provider took the magnet but had not finished fetching it in time.
 *
 * Typed so it is distinguishable from an actual failure: this is the ordinary uncached path, and
 * reporting it as a dead source is what made "try again in a few minutes" look like "this is
 * broken".
 */
class DebridNotReadyException(message: String) : IllegalStateException(message)

/** Raised for an HTTP status a provider answered with, so the classifier can read it. */
class DebridHttpException(val statusCode: Int, message: String) : IllegalStateException(message)

/** Every provider implements this; DebridManager is the only thing that talks to them. */
interface DebridProviderClient {
  val name: String

  /**
   * Whether this provider can be asked what it already holds.
   *
   * False is not the same as "holds nothing": Real-Debrid switched off its instant-availability
   * endpoint and published no replacement, so nobody can ask it — yet it takes a magnet and serves
   * it perfectly well. Asking anyway produced a "no" that read as "this will not play", and cost a
   * walk through the account's library on every stream list to produce it. A provider that cannot
   * answer is left out of the question entirely, and its sources carry no badge either way.
   */
  val supportsCacheCheck: Boolean get() = true

  suspend fun validate(): DebridValidation

  /**
   * Which of [infoHashes] this provider already holds, as lowercase hash -> cached.
   *
   * [names] maps a hash to what the release is called. Only Deepbrid reads it — it exposes no
   * info-hash anywhere in its API, so a hash on its own is a question it cannot answer.
   */
  suspend fun checkCache(infoHashes: List<String>, names: Map<String, String> = emptyMap()): Map<String, Boolean>

  suspend fun addMagnet(magnetLink: String): String

  suspend fun getTorrentInfo(torrentId: String): DebridTorrentInfo

  suspend fun getStreamLinks(torrentId: String, fileIds: List<String> = emptyList()): List<DebridStreamLink>

  suspend fun unrestrictLink(url: String): DebridStreamLink

  /** Whether Cloud Manager can browse this service. The four official services can. */
  val supportsCloudBrowse: Boolean get() = false

  /**
   * One level of the service's cloud. [folderId] null is the root: torrents/transfers as
   * folders, plus any loose files the service lists there. Opening a folder lists its files.
   */
  suspend fun listCloud(folderId: String? = null): List<DebridCloudItem> =
    throw IllegalStateException("This service does not offer cloud browsing")

  /** A playable/downloadable link for one cloud file. */
  suspend fun resolveCloudItem(item: DebridCloudItem, folderId: String? = null): DebridStreamLink =
    item.link?.takeIf { it.isNotBlank() }?.let { DebridStreamLink(it, item.name, item.size) }
      ?: throw IllegalStateException("No playable link for this file")
}

/** Providers the app can talk to, and what to call them. Mirrors SUPPORTED_DEBRID_PROVIDERS. */
internal val SUPPORTED_DEBRID_PROVIDERS = listOf(
  "real-debrid" to "Real-Debrid",
  "alldebrid" to "AllDebrid",
  "premiumize" to "Premiumize",
  "torbox" to "TorBox",
  "debrid-link" to "Debrid-Link",
  "deepbrid" to "Deepbrid",
)
