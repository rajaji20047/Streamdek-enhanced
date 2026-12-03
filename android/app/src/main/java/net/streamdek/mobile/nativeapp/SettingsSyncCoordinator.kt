package net.streamdek.mobile.nativeapp

import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal data class SettingsSyncOwner(val accountId: String, val profileId: String, val generation: Long)

/**
 * How long a key this device just uploaded stays protected from a download.
 *
 * The server may take a moment to apply an upload, and a download landing in that gap returns the
 * stale document — which would otherwise overwrite the values just set with the ones they
 * replaced. A minute covers several account-watch ticks (15 s) and any foreground refresh, while a
 * genuine change made elsewhere to the same key still lands within a minute.
 */
private const val UPLOAD_PROTECTION_MS = 60_000L

/** One network operation at a time, with identity captured before the first suspension. */
internal class SettingsSyncCoordinator(
  private val currentOwner: () -> SettingsSyncOwner?,
  private val pending: () -> PendingSettingsWrite,
  private val snapshot: () -> CloudPlaybackPreferences,
  private val upload: suspend (SettingsSyncOwner, CloudPlaybackPreferences) -> Result<Unit>,
  private val download: suspend (SettingsSyncOwner) -> Result<CloudPlaybackPreferences>,
  private val applyRemote: (CloudPlaybackPreferences) -> Unit,
  private val diagnostic: (String) -> Unit = ::settingsDiagnostic,
  /** Clock for the upload-protection window; replaced in tests. */
  private val clock: () -> Long = { SystemClock.elapsedRealtime() },
) {
  private val mutex = Mutex()
  /** Pref keys this device uploaded, and when (elapsed realtime), for the protection window. */
  private val recentlyUploaded = mutableMapOf<String, Long>()

  suspend fun flush(owner: SettingsSyncOwner): Result<Unit> = mutex.withLock { flushLocked(owner) }

  private suspend fun flushLocked(owner: SettingsSyncOwner): Result<Unit> {
    while (currentOwner() == owner) {
      val sent = pending()
      if (sent.keys.isEmpty()) return Result.success(Unit)
      val result = upload(owner, SettingsSyncRegistry.select(snapshot(), sent.keys))
      result.exceptionOrNull()?.let { if (it is CancellationException) throw it }
      if (result.isFailure) {
        diagnostic("upload_failed pending=${sent.keys.size} type=${result.exceptionOrNull()?.javaClass?.simpleName}")
        return result
      }
      sent.acknowledge()
      // Remember what went up, and when: a download landing before the server has applied the
      // upload returns the stale document, and the next reconcile must not let it overwrite the
      // values this device just set. The keys are acknowledged now, so pending() alone would
      // no longer protect them.
      val now = clock()
      sent.keys.forEach { recentlyUploaded[it] = now }
      diagnostic("upload_acknowledged keys=${sent.keys.size}")
    }
    return Result.success(Unit)
  }

  suspend fun reconcile(owner: SettingsSyncOwner): Result<Unit> = mutex.withLock {
    if (currentOwner() != owner) return@withLock Result.success(Unit)
    // Captured before the flush: the flush acknowledges the keys it uploads, so reading the
    // pending set after it would leave the download unprotected — and a download that lands
    // before the server has applied the upload would then overwrite the values this device
    // just set with the stale ones it just replaced (home rows turned on, then sign-in
    // turned them off again). A key this device changed stays protected from the download
    // in the same reconcile either way. Keys an earlier flush already acknowledged stay
    // protected for the upload window as well: the tap's own flush is long done by the time
    // the account watcher or a foreground refresh reconciles, and the download it fetches
    // can still be the pre-upload document.
    val recent = recentlyUploadedKeys()
    val protected = SettingsSyncRegistry.protectedKeys(pending().keys + recent)
    val uploaded = flushLocked(owner)
    if (currentOwner() != owner) return@withLock Result.success(Unit)
    val fetched = download(owner)
    fetched.exceptionOrNull()?.let { if (it is CancellationException) throw it }
    fetched.onSuccess { remote ->
      if (currentOwner() == owner) {
        applyRemote(SettingsSyncRegistry.select(remote, SettingsSyncRegistry.syncedKeys - protected))
        diagnostic("cloud_hydrated protected=${protected.size} recent=${recent.size}")
      } else diagnostic("stale_owner_response_ignored")
    }.onFailure { diagnostic("download_failed type=${it.javaClass.simpleName}") }
    if (uploaded.isFailure) uploaded else fetched.map { Unit }
  }

  /** Keys uploaded within the protection window, with older entries pruned. */
  private fun recentlyUploadedKeys(now: Long = clock()): Set<String> {
    val cutoff = now - UPLOAD_PROTECTION_MS
    recentlyUploaded.entries.removeAll { it.value <= cutoff }
    return recentlyUploaded.keys.toSet()
  }
}
