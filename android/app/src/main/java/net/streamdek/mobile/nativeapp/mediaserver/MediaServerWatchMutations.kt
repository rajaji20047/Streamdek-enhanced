package net.streamdek.mobile.nativeapp.mediaserver

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The in-flight / just-confirmed watched state for personal media servers, ported from official
 * StreamDek 2.2.10 (`net.streamdek.mobile.nativeapp.mediaserver.MediaServerWatchMutations`).
 *
 * Official stages the *key* of the item/episode being toggled, never the watched flag itself:
 * while a `setWatched` call is in flight the row is pending, and for 30 s after a confirmed
 * success it stays hidden, so a Continue Watching refresh that re-fetches before the server has
 * applied the scrobble cannot resurrect the just-watched row. In-memory only, lifetime of the
 * view model; nothing here is persisted.
 *
 * `isPending` and [visibilityRevision] are defined for parity but wired to nothing, exactly as
 * in official 2.2.10, where they have zero callers.
 */
class MediaServerWatchMutations {

    private val mutex = Mutex()
    private val revision = AtomicLong(0L)
    private val pending: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val confirmedUntil = ConcurrentHashMap<String, Long>()
    private val visibility = MutableStateFlow(0L)

    /** Emits the revision whenever the staged state changes; nothing collects it yet. */
    val visibilityRevision: StateFlow<Long> = visibility.asStateFlow()

    /**
     * The staged identity of one toggle: the owner scope, the encoded reference, and the episode
     * season/number (both blank for a movie / whole title). The watched flag is not part of it.
     */
    fun key(ref: MediaServerReference, episode: MediaServerEpisode?, scope: String = ""): String =
        "$scope|${ref.encode()}:${episode?.seasonNumber ?: ""}:${episode?.episodeNumber ?: ""}"

    /** Marks [ref]/[episode] in flight. Returns true when the key was newly staged. */
    fun stage(ref: MediaServerReference, episode: MediaServerEpisode?, scope: String = ""): Boolean {
        if (!pending.add(key(ref, episode, scope))) return false
        changed()
        return true
    }

    /**
     * Stages the toggle, calls the provider with a 20 s timeout, and on confirmed success keeps
     * the row hidden for 30 s. Returns false (and stages nothing lasting) when the provider does
     * not own [ref], when the call times out, or when it throws or returns false.
     */
    suspend fun setWatched(
        provider: MediaServerProvider,
        ref: MediaServerReference,
        episode: MediaServerEpisode?,
        watched: Boolean,
        scope: String = "",
    ): Boolean {
        if (provider.id != ref.provider) return false
        val key = key(ref, episode, scope)
        stage(ref, episode, scope)
        val ok = mutex.withLock {
            revision.incrementAndGet()
            val result = withTimeoutOrNull(WATCH_TIMEOUT_MS) {
                runCatching { provider.setWatched(ref, episode, watched) }.getOrDefault(false)
            } == true
            revision.incrementAndGet()
            result
        }
        if (ok) {
            val now = System.currentTimeMillis()
            confirmedUntil.entries.removeIf { it.value <= now }
            if (confirmedUntil.size >= MAX_CONFIRMED) confirmedUntil.clear()
            confirmedUntil[key] = now + CONFIRM_WINDOW_MS
        } else {
            confirmedUntil.remove(key)
        }
        pending.remove(key)
        changed()
        return ok
    }

    /** The revision at this moment; pairs with [isCurrent] for refresh staleness checks. */
    fun snapshot(): Long = revision.get()

    /** True when no staged change has happened since [snapshot] was taken. */
    fun isCurrent(snapshot: Long): Boolean = revision.get() == snapshot

    /** True while a toggle for [ref]/[episode] is still in flight. */
    fun isPending(ref: MediaServerReference, episode: MediaServerEpisode?, scope: String = ""): Boolean =
        pending.contains(key(ref, episode, scope))

    /**
     * True when a Continue Watching row for [ref]/[episode] must be dropped from a refresh:
     * while its toggle is in flight, or for 30 s after the server confirmed it.
     *
     * INTENDED semantics, not the literal dex bytes: official 2.2.10's `isHidden` reads
     * `!pending.contains(key) || until > now` (verified opcodes 0x39 if-nez, 0x3d if-lez, 0x28
     * goto, 0x3c if-gtz), which returns true for every row that is NOT in flight and would drop
     * the whole Continue Watching list. The formula below is the one that fits the feature and
     * the verified filter direction (drop iff `isHidden`); copying the literal bytes would break
     * Continue Watching in the fork.
     */
    fun isHidden(ref: MediaServerReference, episode: MediaServerEpisode?, scope: String = ""): Boolean {
        val key = key(ref, episode, scope)
        val until = confirmedUntil[key] ?: 0L
        val now = System.currentTimeMillis()
        if (until > 0 && until <= now) confirmedUntil.remove(key, until)
        return pending.contains(key) || until > now
    }

    private fun changed() {
        visibility.value = revision.incrementAndGet()
    }

    companion object {
        /** How long a provider's `setWatched` may take before the toggle counts as failed. */
        const val WATCH_TIMEOUT_MS = 20_000L

        /** How long a confirmed toggle keeps its row hidden from Continue Watching refreshes. */
        const val CONFIRM_WINDOW_MS = 30_000L

        /** Confirmed entries are cleared wholesale once this many are held. */
        const val MAX_CONFIRMED = 500
    }
}
