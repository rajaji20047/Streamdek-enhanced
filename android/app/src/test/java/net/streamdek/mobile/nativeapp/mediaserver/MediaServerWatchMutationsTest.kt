package net.streamdek.mobile.nativeapp.mediaserver

import kotlinx.coroutines.runBlocking
import net.streamdek.mobile.nativeapp.AddonStream
import net.streamdek.mobile.nativeapp.EpisodeItem
import net.streamdek.mobile.nativeapp.MediaDetail
import net.streamdek.mobile.nativeapp.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The staged watch-state from official 2.2.10, with no Android dependency: the class only uses
 * ConcurrentHashMap, AtomicLong, Mutex and StateFlow, so plain JUnit + runBlocking covers it.
 *
 * Not covered here: the 30 s confirm window expiring (needs virtual time; kotlinx-coroutines-test
 * is not a test dependency) and the 20 s provider timeout (needs a 20 s stall). Both are plain
 * constants in the class, not branching logic.
 */
class MediaServerWatchMutationsTest {

    private val ref = MediaServerReference("plex", "server1", "123")
    private val episode = MediaServerEpisode(1, 2)
    private val scope = "user1:profile1"

    private class FakeProvider(
        override val id: String = "plex",
        var result: Boolean = true,
        var throwOnSetWatched: Boolean = false,
    ) : MediaServerProvider {
        override val label: String = "Plex"
        var setWatchedCalls = 0

        override fun setServers(servers: List<DiscoveredMediaServer>) = TODO("unused in this test")
        override suspend fun connect(force: Boolean) = TODO("unused in this test")
        override fun reachability(serverId: String): MediaServerReachability = TODO("unused in this test")
        override suspend fun libraries(serverId: String, force: Boolean): List<MediaServerLibrary> = TODO("unused in this test")
        override suspend fun rows(includeCollections: Boolean): List<MediaServerRow> = TODO("unused in this test")
        override suspend fun continueWatching(): List<MediaServerResume> = TODO("unused in this test")
        override suspend fun browse(serverId: String, libraryKey: String, start: Int, size: Int, sort: MediaServerSort): MediaServerPage = TODO("unused in this test")
        override suspend fun collection(ref: MediaServerReference, start: Int, size: Int): MediaServerPage = TODO("unused in this test")
        override suspend fun detail(ref: MediaServerReference): MediaDetail? = TODO("unused in this test")
        override suspend fun season(ref: MediaServerReference, seasonNumber: Int): List<EpisodeItem>? = TODO("unused in this test")
        override suspend fun search(query: String, limit: Int): List<MediaItem> = TODO("unused in this test")
        override suspend fun streams(ref: MediaServerReference, episode: MediaServerEpisode?, context: MediaServerPlaybackContext): List<AddonStream> = TODO("unused in this test")
        override suspend fun progress(ref: MediaServerReference, episode: MediaServerEpisode?): MediaServerProgress? = TODO("unused in this test")
        override suspend fun seriesProgress(ref: MediaServerReference): List<MediaServerEpisodeProgress> = TODO("unused in this test")
        override suspend fun reportProgress(ref: MediaServerReference, episode: MediaServerEpisode?, positionMs: Long, durationMs: Long, state: MediaServerPlaybackState) = TODO("unused in this test")

        override suspend fun setWatched(ref: MediaServerReference, episode: MediaServerEpisode?, watched: Boolean): Boolean {
            setWatchedCalls++
            if (throwOnSetWatched) throw IllegalStateException("server away")
            return result
        }

        override suspend fun setSeasonWatched(ref: MediaServerReference, seasonNumber: Int, watched: Boolean): Boolean = TODO("unused in this test")
        override suspend fun removeFromContinueWatching(ref: MediaServerReference, episode: MediaServerEpisode?): Boolean = TODO("unused in this test")
        override fun reset() = TODO("unused in this test")
    }

    @Test
    fun `key carries scope reference and episode but not the watched flag`() {
        val mutations = MediaServerWatchMutations()
        assertEquals("$scope|${ref.encode()}:1:2", mutations.key(ref, episode, scope))
        assertEquals("$scope|${ref.encode()}::", mutations.key(ref, null, scope))
    }

    @Test
    fun `stage marks pending once and reports whether it was new`() {
        val mutations = MediaServerWatchMutations()
        assertFalse(mutations.isPending(ref, episode, scope))
        assertTrue(mutations.stage(ref, episode, scope))
        assertTrue(mutations.isPending(ref, episode, scope))
        assertFalse(mutations.stage(ref, episode, scope))
    }

    @Test
    fun `confirmed toggle stays hidden and is no longer pending`() = runBlocking {
        val mutations = MediaServerWatchMutations()
        val provider = FakeProvider(result = true)
        assertTrue(mutations.setWatched(provider, ref, episode, true, scope))
        assertEquals(1, provider.setWatchedCalls)
        assertFalse(mutations.isPending(ref, episode, scope))
        assertTrue(mutations.isHidden(ref, episode, scope))
    }

    @Test
    fun `failed toggle is not hidden and unstages`() = runBlocking {
        val mutations = MediaServerWatchMutations()
        val provider = FakeProvider(result = false)
        assertFalse(mutations.setWatched(provider, ref, episode, true, scope))
        assertFalse(mutations.isPending(ref, episode, scope))
        assertFalse(mutations.isHidden(ref, episode, scope))
    }

    @Test
    fun `throwing provider counts as failure`() = runBlocking {
        val mutations = MediaServerWatchMutations()
        val provider = FakeProvider(throwOnSetWatched = true)
        assertFalse(mutations.setWatched(provider, ref, episode, true, scope))
        assertFalse(mutations.isHidden(ref, episode, scope))
    }

    @Test
    fun `provider that does not own the reference is never called`() = runBlocking {
        val mutations = MediaServerWatchMutations()
        val provider = FakeProvider(id = "jellyfin")
        assertFalse(mutations.setWatched(provider, ref, episode, true, scope))
        assertEquals(0, provider.setWatchedCalls)
        assertFalse(mutations.isPending(ref, episode, scope))
        assertFalse(mutations.isHidden(ref, episode, scope))
    }

    @Test
    fun `movie with no episode hides by title key`() = runBlocking {
        val mutations = MediaServerWatchMutations()
        assertTrue(mutations.setWatched(FakeProvider(), ref, null, true, scope))
        assertTrue(mutations.isHidden(ref, null, scope))
        assertFalse(mutations.isHidden(ref, episode, scope))
    }

    @Test
    fun `revision moves on a toggle so a stale snapshot is not current`() = runBlocking {
        val mutations = MediaServerWatchMutations()
        val before = mutations.snapshot()
        assertTrue(mutations.isCurrent(before))
        mutations.setWatched(FakeProvider(), ref, episode, true, scope)
        assertFalse(mutations.isCurrent(before))
        assertTrue(mutations.isCurrent(mutations.snapshot()))
    }
}
