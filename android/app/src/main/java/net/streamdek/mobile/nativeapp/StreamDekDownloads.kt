package net.streamdek.mobile.nativeapp

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.database.ExoDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import androidx.media3.exoplayer.offline.DefaultDownloaderFactory
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.offline.Downloader
import androidx.media3.exoplayer.offline.DownloaderFactory
import androidx.media3.exoplayer.scheduler.Scheduler
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.streamdek.mobile.R
import org.json.JSONObject

private const val TAG = "StreamDekDownloads"

enum class DownloadState { QUEUED, DOWNLOADING, PAUSED, COMPLETED, FAILED, REMOVING }

/**
 * Which title a download is actually of.
 *
 * A download is keyed by its stream URL, which says nothing about the media. Without this, a
 * downloaded title played back had no id, artwork or episode numbers to record against, so its
 * Continue Watching entry was keyed on the download hash: no poster, and tapping it resolved that
 * hash as a catalogue id and opened whatever it happened to match.
 */
data class DownloadMedia(
  val mediaId: String,
  val mediaType: String,
  val title: String,
  val year: String? = null,
  val poster: String? = null,
  val backdrop: String? = null,
  val titleLogo: String? = null,
  val seasonNumber: Int? = null,
  val episodeNumber: Int? = null,
  val episodeTitle: String? = null,
  val runtimeMinutes: Int? = null,
) {
  /** True once the download carries a real catalogue id, rather than a legacy title-only record. */
  val isResolvable: Boolean get() = mediaId.isNotBlank()
}

/** Plain, non-experimental view of a Media3 [Download] - keeps `@UnstableApi` Media3 offline
 * types out of [AppUiState] and the rest of the app so the opt-in doesn't have to spread
 * through every place that touches ui state. */
data class DownloadEntry(
  val id: String,
  val title: String,
  val url: String,
  val state: DownloadState,
  val percentDownloaded: Float,
  val startTimeMs: Long,
  val media: DownloadMedia,
  val bytesDownloaded: Long = 0L,
  /** The server's stated length, or a non-positive value when it gave none (HLS never does). */
  val contentLength: Long = -1L,
  /** Measured while downloading; null until there have been two readings to compare. */
  val bytesPerSecond: Double? = null,
)

/**
 * Opt-in offline downloads, built on Media3's own [DownloadManager]/[DownloadService] rather
 * than a hand-rolled downloader - it already handles progressive and HLS VOD downloads,
 * progress, pause/resume, and persistence. Scope: streams playable through the Media3/
 * ExoPlayer engine only (a plain HTTP(S) `url`, not `infoHash` torrent streams) and never
 * live channels, since there's no single finite file to save for those.
 */
@OptIn(UnstableApi::class)
object StreamDekDownloads {
  private const val DOWNLOAD_DIRECTORY = "downloads"
  internal const val DEFAULT_USER_AGENT = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36 StreamDek/1.0"

  @Volatile private var manager: DownloadManager? = null
  @Volatile private var cache: Cache? = null
  private lateinit var appContext: Context

  @Synchronized
  fun initialize(context: Context) {
    if (manager != null) return
    appContext = context.applicationContext
    val databaseProvider = ExoDatabaseProvider(appContext)
    val downloadDirectory = File(appContext.getExternalFilesDir(null) ?: appContext.filesDir, DOWNLOAD_DIRECTORY)
    val downloadCache = SimpleCache(downloadDirectory, NoOpCacheEvictor(), databaseProvider)
    cache = downloadCache
    val httpDataSourceFactory = DefaultHttpDataSource.Factory().setUserAgent(DEFAULT_USER_AGENT).setAllowCrossProtocolRedirects(true)
    val cacheDataSourceFactory = CacheDataSource.Factory().setCache(downloadCache).setUpstreamDataSourceFactory(httpDataSourceFactory)
    val executor = Executor(Runnable::run)
    val defaultDownloaderFactory = DefaultDownloaderFactory(cacheDataSourceFactory, executor)
    manager = DownloadManager(
      appContext,
      DefaultDownloadIndex(databaseProvider),
      ResilientDownloaderFactory(downloadCache, executor, defaultDownloaderFactory),
    ).apply {
      maxParallelDownloads = 2
      // Done, failed and paused get a notification of their own; see [DownloadNotifications].
      addListener(DownloadNotifications.listener(appContext))
    }
  }

  internal fun manager(): DownloadManager = manager ?: error("StreamDekDownloads.initialize() was not called")

  private fun currentDownloads(): List<Download> = runCatching {
    manager?.downloadIndex?.getDownloads()?.use { cursor ->
      buildList { while (cursor.moveToNext()) add(cursor.download) }
    }
  }.getOrNull().orEmpty()

  /**
   * Every download, with live progress for the ones in flight.
   *
   * The index is the complete list, but the manager only writes progress into it every few seconds
   * — too coarse to measure a speed from. Its in-memory list carries the same downloads with the
   * byte count as of now, so those take precedence.
   */
  fun currentDownloadEntries(): List<DownloadEntry> {
    val live = runCatching { manager?.currentDownloads.orEmpty() }.getOrDefault(emptyList()).associateBy { it.request.id }
    return currentDownloads().map { (live[it.request.id] ?: it).toEntry() }
  }

  internal fun entryOf(download: Download): DownloadEntry = download.toEntry()

  internal fun getDownload(id: String): Download? =
    currentDownloads().firstOrNull { it.request.id == id }

  /**
   * Whether a download can be exported, and as what (Phase A: progressive downloads only).
   *
   * Segmented (HLS/DASH) downloads are stored as many small segments, not one container file,
   * and need the Transformer to mux them (Phase B). The closest existing reason string is
   * [R.string.download_export_container]: the media is not sitting in a single exportable
   * container. No new string is added for the Phase A gap.
   */
  internal suspend fun exportCapability(download: Download): DownloadExportCapability = withContext(Dispatchers.IO) {
    if (download.state != Download.STATE_COMPLETED) {
      return@withContext DownloadExportCapability(null, R.string.download_export_not_complete)
    }
    // The fork always writes the media record into request.data at download time, so this
    // never fires for a fork download; kept for parity with official, where a missing data
    // blob means the file cannot be attributed and is treated as protected.
    val requestData = download.request.data
    if (requestData == null || requestData.isEmpty()) {
      return@withContext DownloadExportCapability(null, R.string.download_export_protected)
    }
    if (!isProgressiveDownload(download)) {
      return@withContext DownloadExportCapability(null, R.string.download_export_container)
    }
    val format = sniffCachedFormat(download)
    if (format == null) {
      DownloadExportCapability(null, R.string.download_export_container)
    } else {
      DownloadExportCapability(format, null)
    }
  }

  /**
   * Official's `m90.o()`: a `content:`/`file:` URI is never progressive; otherwise the
   * content type must read as OTHER and the first 4096 bytes must already be on disk, so the
   * sniffer can read them without touching the network.
   *
   * The mime type is passed as the override exactly as official does it: a mime string never
   * matches a segmented extension, so this check on its own cannot tell HLS/DASH apart — the
   * cached-bytes test and the sniffer are what keep segmented media out.
   */
  private fun isProgressiveDownload(download: Download): Boolean {
    val uri = download.request.uri
    when (uri.scheme?.lowercase()) {
      "content", "file" -> return false
    }
    if (Util.inferContentType(uri, download.request.mimeType) != C.CONTENT_TYPE_OTHER) return false
    val downloadCache = cache ?: return false
    // isCached over [0, 4096) rather than a first-span length check: it answers the same
    // question the sniffer asks — can the first 4096 bytes be read from disk — and also
    // covers a file cached as several contiguous spans.
    return downloadCache.isCached(download.cacheKey(), 0, DOWNLOAD_EXPORT_SNIFF_BYTES.toLong())
  }

  /** Reads the first bytes of the cached file through the cache-only factory and sniffs them. */
  private fun sniffCachedFormat(download: Download): DownloadFileFormat? {
    val dataSource = cacheOnlyDataSourceFactory().createDataSource()
    val header = ByteArray(DOWNLOAD_EXPORT_SNIFF_BYTES)
    return try {
      dataSource.open(DataSpec(download.request.uri, 0, DOWNLOAD_EXPORT_SNIFF_BYTES.toLong(), download.cacheKey()))
      var read = 0
      while (read < DOWNLOAD_EXPORT_SNIFF_BYTES) {
        val count = dataSource.read(header, read, DOWNLOAD_EXPORT_SNIFF_BYTES - read)
        if (count == C.RESULT_END_OF_INPUT || count <= 0) break
        read += count
      }
      if (read == 0) null
      else sniffDownloadFormat(header, read) ?: formatFromExtensionOrMime(download.request.uri, download.request.mimeType)
    } catch (_: IOException) {
      null
    } finally {
      runCatching { dataSource.close() }
    }
  }

  /**
   * Exports a progressive download to a temp file in the cache dir, returning the file and
   * the format it was sniffed as. The temp file is deleted on any failure; the caller owns
   * it on success (it is deleted once it has been copied to the user's chosen location).
   */
  internal suspend fun exportToTempFile(
    download: Download,
    onProgress: (Int) -> Unit = {},
  ): ExportedDownload = withContext(Dispatchers.IO) {
    val capability = exportCapability(download)
    val format = capability.format ?: throw ExportFailedException(capability.reason ?: R.string.download_export_failed)
    val tempFile = File.createTempFile("download-export-", "." + format.extension, appContext.cacheDir)
    val dataSource = cacheOnlyDataSourceFactory().createDataSource()
    try {
      val length = if (download.contentLength > 0) download.contentLength else C.LENGTH_UNSET.toLong()
      dataSource.open(DataSpec(download.request.uri, 0, length, download.cacheKey()))
      onProgress(0)
      var written = 0L
      var lastReported = 0
      FileOutputStream(tempFile).use { out ->
        val buffer = ByteArray(128 * 1024)
        while (true) {
          val count = dataSource.read(buffer, 0, buffer.size)
          if (count == C.RESULT_END_OF_INPUT || count <= 0) break
          out.write(buffer, 0, count)
          written += count
          if (download.contentLength > 0) {
            val percent = ((written * 100L) / download.contentLength).toInt().coerceIn(0, 100)
            if (percent != lastReported) {
              lastReported = percent
              onProgress(percent)
            }
          }
        }
      }
      if (written == 0L) throw ExportFailedException(R.string.download_export_missing)
      if (download.contentLength > 0 && written != download.contentLength) {
        throw ExportFailedException(R.string.download_export_missing)
      }
      onProgress(100)
      ExportedDownload(tempFile, format)
    } catch (e: ExportFailedException) {
      tempFile.delete()
      throw e
    } catch (e: IOException) {
      tempFile.delete()
      throw ExportFailedException(R.string.download_export_missing, cause = e)
    } finally {
      runCatching { dataSource.close() }
    }
  }

  /**
   * Copies an exported temp file to the URI the user picked, then deletes the temp file —
   * on success, on failure, and when the copy itself throws.
   */
  internal suspend fun copyToUri(tempFile: File, uri: Uri, onProgress: (Int) -> Unit = {}) {
    withContext(Dispatchers.IO) {
      try {
        val out = appContext.contentResolver.openOutputStream(uri, "wt")
          ?: throw ExportFailedException(null)
        val total = tempFile.length()
        var copied = 0L
        var lastReported = 0
        FileInputStream(tempFile).use { input ->
          out.use {
            val buffer = ByteArray(128 * 1024)
            while (true) {
              val count = input.read(buffer)
              if (count < 0) break
              it.write(buffer, 0, count)
              copied += count
              if (total > 0) {
                val percent = ((copied * 100L) / total).toInt().coerceIn(0, 100)
                if (percent != lastReported) {
                  lastReported = percent
                  onProgress(percent)
                }
              }
            }
            it.flush()
          }
        }
        onProgress(100)
      } catch (e: ExportFailedException) {
        throw e
      } catch (e: IOException) {
        throw ExportFailedException(null, cause = e)
      } finally {
        tempFile.delete()
      }
    }
  }

  /**
   * The export read source: the shared download cache, read-only, over an upstream that
   * throws on any cache miss — same shape as official's `m90.u()`, built on the existing
   * [wrapWithDownloadCache] so an export can never silently re-download over the network.
   * If downloads were never initialised the cache is absent and the factory falls back to
   * the throwing upstream, so every read fails instead of going to the network.
   */
  private fun cacheOnlyDataSourceFactory(): DataSource.Factory =
    wrapWithDownloadCache(DataSource.Factory { OfflineOnlyDataSource() })

  fun startDownload(
    id: String,
    url: String,
    media: DownloadMedia,
    mimeType: String? = null,
    headers: Map<String, String> = emptyMap(),
    serverDownload: Boolean = false,
    downloadOwner: String? = null,
  ) {
    val resolvedMime = mimeType?.takeIf { it.isNotBlank() } ?: inferMimeType(url)
    val request = DownloadRequest.Builder(id, android.net.Uri.parse(url))
      .apply { if (!resolvedMime.isNullOrBlank()) setMimeType(resolvedMime) }
      .setData(encodeMedia(media, headers, serverDownload, downloadOwner).toByteArray(Charsets.UTF_8))
      .build()
    DownloadService.sendAddDownload(appContext, StreamDekDownloadService::class.java, request, true)
  }

  fun inferMimeType(url: String?, hint: String? = null): String? {
    val lower = (url.orEmpty() + " " + hint.orEmpty()).lowercase()
    return when {
      lower.contains(".mpd") || lower.contains("dash") -> androidx.media3.common.MimeTypes.APPLICATION_MPD
      lower.contains(".m3u8") || lower.contains("hls") -> androidx.media3.common.MimeTypes.APPLICATION_M3U8
      lower.contains(".mkv") -> androidx.media3.common.MimeTypes.VIDEO_MATROSKA
      lower.contains(".mp4") -> androidx.media3.common.MimeTypes.VIDEO_MP4
      else -> null
    }
  }

  fun parseHeadersFromData(data: ByteArray?): Map<String, String> {
    if (data == null || data.isEmpty()) return emptyMap()
    val raw = runCatching { String(data, Charsets.UTF_8) }.getOrNull() ?: return emptyMap()
    val json = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
    val hJson = json.optJSONObject("headers") ?: return emptyMap()
    val result = mutableMapOf<String, String>()
    val keys = hJson.keys()
    while (keys.hasNext()) {
      val k = keys.next()
      result[k] = hJson.optString(k)
    }
    return result
  }

  fun removeDownload(id: String) {
    DownloadRateSampler.forget(id)
    DownloadService.sendRemoveDownload(appContext, StreamDekDownloadService::class.java, id, false)
  }

  /** Holds one download where it is. Its partial file stays, and [resumeDownload] carries on from it. */
  fun pauseDownload(id: String) {
    DownloadRateSampler.forget(id)
    DownloadService.sendSetStopReason(appContext, StreamDekDownloadService::class.java, id, DownloadNotifications.STOP_REASON_PAUSED, false)
  }

  fun resumeDownload(id: String) {
    DownloadService.sendSetStopReason(appContext, StreamDekDownloadService::class.java, id, Download.STOP_REASON_NONE, false)
  }

  /**
   * The media record is stashed in [DownloadRequest.data] at download time - Media3's request
   * model has no fields of its own for any of this, and `data` is exactly what it exposes for it.
   */
  private fun encodeMedia(media: DownloadMedia, headers: Map<String, String> = emptyMap(), serverDownload: Boolean = false, downloadOwner: String? = null): String = JSONObject()
    .put("v", MEDIA_DATA_VERSION)
    .put("mediaId", media.mediaId)
    .put("mediaType", media.mediaType)
    .put("title", media.title)
    .put("year", media.year)
    .put("poster", media.poster)
    .put("backdrop", media.backdrop)
    .put("titleLogo", media.titleLogo)
    .put("seasonNumber", media.seasonNumber)
    .put("episodeNumber", media.episodeNumber)
    .put("episodeTitle", media.episodeTitle)
    .put("runtimeMinutes", media.runtimeMinutes)
    .apply {
      if (headers.isNotEmpty()) {
        put("headers", JSONObject(headers))
      }
      if (serverDownload) put("serverDownload", true)
      if (!downloadOwner.isNullOrBlank()) put("downloadOwner", downloadOwner)
    }
    .toString()

  private fun decodeMedia(download: Download): DownloadMedia = parseDownloadMedia(
    raw = download.request.data.takeIf { it.isNotEmpty() }?.let { String(it, Charsets.UTF_8) },
    fallbackTitle = download.request.uri.lastPathSegment.orEmpty().ifBlank { "Download" },
  )

  /** Wraps [upstream] with the shared download cache in read-only mode: a URL that was
   * previously downloaded plays back from disk with no network needed, but ordinary streaming
   * of anything else is never written into this cache (it uses [NoOpCacheEvictor], which never
   * evicts - writing ad-hoc playback into it would grow it unbounded). Falls back to [upstream]
   * unchanged if downloads haven't been initialized yet. */
  fun wrapWithDownloadCache(upstream: androidx.media3.datasource.DataSource.Factory): androidx.media3.datasource.DataSource.Factory {
    val downloadCache = cache ?: return upstream
    return CacheDataSource.Factory()
      .setCache(downloadCache)
      .setUpstreamDataSourceFactory(upstream)
      .setCacheWriteDataSinkFactory(null)
      .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
  }

  private fun Download.toEntry(): DownloadEntry {
    val media = decodeMedia(this)
    val downloading = state == Download.STATE_DOWNLOADING
    val rate = if (downloading) {
      DownloadRateSampler.sample(request.id, bytesDownloaded, SystemClock.elapsedRealtime())
    } else {
      DownloadRateSampler.forget(request.id)
      null
    }
    return DownloadEntry(
      id = request.id,
      title = media.title,
      url = request.uri.toString(),
      state = when (state) {
        Download.STATE_COMPLETED -> DownloadState.COMPLETED
        Download.STATE_FAILED -> DownloadState.FAILED
        Download.STATE_REMOVING -> DownloadState.REMOVING
        Download.STATE_STOPPED -> DownloadState.PAUSED
        Download.STATE_QUEUED, Download.STATE_RESTARTING -> DownloadState.QUEUED
        else -> DownloadState.DOWNLOADING
      },
      percentDownloaded = percentDownloaded,
      startTimeMs = startTimeMs,
      media = media,
      bytesDownloaded = bytesDownloaded,
      contentLength = contentLength,
      bytesPerSecond = rate,
    )
  }

  private const val MEDIA_DATA_VERSION = 1
}

/** The key a download's bytes are cached under: its custom key, else its URL. */
@OptIn(UnstableApi::class)
private fun Download.cacheKey(): String =
  request.customCacheKey?.takeIf { it.isNotBlank() } ?: request.uri.toString()

/** The export upstream: every read is a cache miss by construction, so it throws instead of
 * ever fetching over the network. Only reached when the cache does not hold the bytes. */
private class OfflineOnlyDataSource : DataSource {
  override fun open(dataSpec: DataSpec): Long = throw IOException("Offline export cache miss")
  override fun read(buffer: ByteArray, offset: Int, length: Int): Int = throw IOException("Offline export cache miss")
  override fun getUri(): Uri? = null
  override fun close() = Unit
  override fun addTransferListener(transferListener: TransferListener) = Unit
}

/**
 * Wraps Media3's downloader factory so a request it cannot build a downloader for fails that one
 * download instead of taking the process down.
 *
 * [DownloadManager] resolves the downloader for a request on its own background thread and does
 * not guard that call, so anything thrown there is an uncaught exception on a bare
 * [android.os.HandlerThread] - a hard process kill. Because the manager re-resolves every download
 * still in the index at startup, a single unbuildable request meant the app died before it could
 * draw, on every launch, with no way in from the UI to delete the download that caused it.
 *
 * The one that happened was a DASH stream queued while the DASH module was missing from the build
 * (now added), but any future gap - an unknown content type, a stripped module, a request written
 * by a newer version - lands in exactly the same place. Failing the download keeps it visible and
 * removable in the Downloads list, which is the state the user can act on.
 */
@OptIn(UnstableApi::class)
private class ResilientDownloaderFactory(
  private val downloadCache: Cache,
  private val executor: Executor,
  private val defaultFactory: DownloaderFactory,
) : DownloaderFactory {
  override fun createDownloader(request: DownloadRequest): Downloader =
    runCatching {
      val baseHeaders = StreamDekDownloads.parseHeadersFromData(request.data)
      val serverHeaders = net.streamdek.mobile.nativeapp.mediaserver.MediaServerAuth.headersFor(request.uri.toString())
      val headers = if (serverHeaders.isEmpty()) baseHeaders else serverHeaders + baseHeaders
      val userAgent = headers["User-Agent"] ?: headers["user-agent"] ?: StreamDekDownloads.DEFAULT_USER_AGENT
      val httpFactory = DefaultHttpDataSource.Factory()
        .setUserAgent(userAgent)
        .setAllowCrossProtocolRedirects(true)
        .setDefaultRequestProperties(headers)
      val cookieUpstream = CookieJarDataSourceFactory(httpFactory, headers)
      val cacheDataSourceFactory = CacheDataSource.Factory()
        .setCache(downloadCache)
        .setUpstreamDataSourceFactory(cookieUpstream)
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

      val inferredMime = request.mimeType?.takeIf { it.isNotBlank() } ?: StreamDekDownloads.inferMimeType(request.uri.toString())
      val mediaItem = androidx.media3.common.MediaItem.Builder()
        .setUri(request.uri)
        .apply {
          if (!inferredMime.isNullOrBlank()) setMimeType(inferredMime)
          if (!request.customCacheKey.isNullOrBlank()) setCustomCacheKey(request.customCacheKey)
        }
        .build()

      when (inferredMime) {
        androidx.media3.common.MimeTypes.APPLICATION_MPD -> androidx.media3.exoplayer.dash.offline.DashDownloader(mediaItem, cacheDataSourceFactory, executor)
        androidx.media3.common.MimeTypes.APPLICATION_M3U8 -> androidx.media3.exoplayer.hls.offline.HlsDownloader(mediaItem, cacheDataSourceFactory, executor)
        androidx.media3.common.MimeTypes.APPLICATION_SS -> androidx.media3.exoplayer.smoothstreaming.offline.SsDownloader(mediaItem, cacheDataSourceFactory, executor)
        else -> {
          val uriPath = request.uri.path.orEmpty().lowercase()
          when {
            uriPath.endsWith(".mpd") -> androidx.media3.exoplayer.dash.offline.DashDownloader(mediaItem, cacheDataSourceFactory, executor)
            uriPath.endsWith(".m3u8") -> androidx.media3.exoplayer.hls.offline.HlsDownloader(mediaItem, cacheDataSourceFactory, executor)
            else -> DefaultDownloaderFactory(cacheDataSourceFactory, executor).createDownloader(request)
          }
        }
      }
    }.getOrElse { error ->
      Log.e(TAG, "No downloader for ${request.uri} (mimeType=${request.mimeType}); falling back to default", error)
      InAppLogger.error("App/Downloads", "No downloader for ${request.uri} (mimeType=${request.mimeType}); falling back to default" + " — " + error?.javaClass?.simpleName)
      runCatching { defaultFactory.createDownloader(request) }.getOrElse { UnsupportedDownloader(error) }
    }
}

/** Reports [cause] as an ordinary download failure, which [DownloadManager] handles by moving the
 * download to [Download.STATE_FAILED]. [remove] succeeds so the user can still delete it. */
@OptIn(UnstableApi::class)
private class UnsupportedDownloader(private val cause: Throwable) : Downloader {
  override fun download(progressListener: Downloader.ProgressListener?): Nothing =
    throw IOException("This source cannot be downloaded on this build.", cause)

  override fun cancel() = Unit

  override fun remove() = Unit
}

/**
 * Reads the media record out of a download's stored `data`.
 *
 * Downloads saved before that record existed hold a bare title string there. Those still list and
 * play; they just have no catalogue id, which [DownloadMedia.isResolvable] reports so callers
 * degrade to playing the file instead of looking the id up and opening an unrelated title.
 */
internal fun parseDownloadMedia(raw: String?, fallbackTitle: String): DownloadMedia {
  if (raw.isNullOrBlank()) return DownloadMedia(mediaId = "", mediaType = "movie", title = fallbackTitle)

  val json = runCatching { JSONObject(raw) }.getOrNull()
    ?: return DownloadMedia(mediaId = "", mediaType = "movie", title = raw)

  fun string(key: String): String? =
    if (json.has(key) && !json.isNull(key)) json.optString(key).takeIf { it.isNotBlank() } else null
  fun int(key: String): Int? = if (json.has(key) && !json.isNull(key)) json.optInt(key) else null

  return DownloadMedia(
    mediaId = string("mediaId").orEmpty(),
    mediaType = string("mediaType") ?: "movie",
    title = string("title") ?: fallbackTitle,
    year = string("year"),
    poster = string("poster"),
    backdrop = string("backdrop"),
    titleLogo = string("titleLogo"),
    seasonNumber = int("seasonNumber"),
    episodeNumber = int("episodeNumber"),
    episodeTitle = string("episodeTitle"),
    runtimeMinutes = int("runtimeMinutes"),
  )
}

@OptIn(UnstableApi::class)
class StreamDekDownloadService : DownloadService(
  NOTIFICATION_ID,
  DownloadService.DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
  CHANNEL_ID,
  R.string.download_channel_name,
  R.string.download_channel_description,
) {
  /** Tapping the notification opens the app, as every other StreamDek notification does. */
  private val contentIntent by lazy {
    packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
      PendingIntent.getActivity(this, NOTIFICATION_ID, launch, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }
  }

  override fun getDownloadManager(): DownloadManager {
    StreamDekDownloads.initialize(applicationContext)
    return StreamDekDownloads.manager()
  }

  override fun getScheduler(): Scheduler? = null

  override fun onTimeout(startId: Int) {
    runCatching { getDownloadManager().pauseDownloads() }
    stopSelf()
  }

  override fun onTimeout(startId: Int, fgsType: Int) {
    runCatching { getDownloadManager().pauseDownloads() }
    stopSelf()
  }

  // Rebuilt by DownloadService every second while anything is running, which is also what keeps
  // the speed reading current when the app itself is closed.
  override fun getForegroundNotification(downloads: MutableList<Download>, notMetRequirements: Int): Notification =
    buildDownloadNotification(
      context = localizedAppContext(this),
      channelId = CHANNEL_ID,
      downloads = downloads.map(StreamDekDownloads::entryOf),
      contentIntent = contentIntent,
    )

  companion object {
    private const val NOTIFICATION_ID = 21001
    private const val CHANNEL_ID = DownloadNotifications.CHANNEL_ID
  }
}
