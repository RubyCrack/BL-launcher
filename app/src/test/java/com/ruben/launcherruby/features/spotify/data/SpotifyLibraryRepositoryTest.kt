package com.ruben.launcherruby.features.spotify.data

import com.ruben.launcherruby.features.spotify.auth.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class SpotifyLibraryRepositoryTest {
    internal class Gateway : SpotifyLibraryGateway {
        val offsets = mutableListOf<Int>(); var playbackCalls = 0; var names = 0; var plays = 0
        var gate: CompletableDeferred<Unit>? = null
        var failure: SpotifyRequestException? = null
        var context = SpotifyPlaybackContext(true, true, null)
        var playbackGate: CompletableDeferred<Unit>? = null
        var playbackFailure: SpotifyRequestException? = null
        var nameFailure: SpotifyRequestException? = null
        var nameGate: CompletableDeferred<Unit>? = null
        var playGate: CompletableDeferred<Unit>? = null
        var queueCalls=0; var skips=0
        var queueValue=SpotifyQueue(SpotifyQueueItem("Actual","Artista"),listOf(SpotifyQueueItem("Siguiente","Artista")))
        var queueGate: CompletableDeferred<Unit>? = null; var skipGate: CompletableDeferred<Unit>? = null
        var queueFailure: SpotifyRequestException? = null; var skipFailure: SpotifyRequestException? = null
        val trackReads = mutableListOf<Pair<String, Int>>()
        val trackPlays = mutableListOf<Pair<String, Int>>()
        var trackGate: CompletableDeferred<Unit>? = null
        var trackRows: List<SpotifyTrackItem?>? = null
        var trackFailure: SpotifyRequestException? = null
        override suspend fun tracks(accessToken: String, playlistId: String, offset: Int): SpotifyTrackPage {
            trackReads += playlistId to offset; trackGate?.await(); trackFailure?.let { throw it }
            return SpotifyTrackPage(offset, 40, trackRows ?: List(20) { SpotifyTrackItem("1111111111111111111111", "Track", "Artist", 90_000) }, offset == 0)
        }
        override suspend fun playTrack(accessToken: String, playlistId: String, position: Int) { trackPlays += playlistId to position }
        override suspend fun playlists(accessToken: String, offset: Int): SpotifyPlaylistPage {
            offsets += offset; gate?.await(); failure?.let { throw it }
            return SpotifyPlaylistPage(offset, 100, (offset until offset + 20).map { SpotifyPlaylist(it.toString().padStart(22, '0'), "Playlist $it") }, offset < 80)
        }
        override suspend fun playback(accessToken: String): SpotifyPlaybackContext { playbackCalls++; playbackGate?.await(); playbackFailure?.let { throw it }; return context }
        override suspend fun playlistName(accessToken: String, playlistId: String): String {
            names++
            nameGate?.await()
            nameFailure?.let { throw it }
            return "Outside page"
        }
        override suspend fun play(accessToken: String, playlistId: String) { plays++; playGate?.await() }
        override suspend fun queue(accessToken: String): SpotifyQueue {
            queueCalls++; queueGate?.await(); queueFailure?.let { throw it }; return queueValue
        }
        override suspend fun skipNext(accessToken: String) { skips++; skipGate?.await(); skipFailure?.let { throw it } }
    }
    internal fun accounts(scopes: String = SpotifyConfig.SCOPES, connected: Boolean = true): SpotifyAccountRepository = SpotifyAccountRepository(object : SpotifyCredentialStore {
        override suspend fun read(profileId: String) = if (connected) SpotifyCredentials("fake", "refresh", scopes.split(' ').toSet(), Long.MAX_VALUE) else null
        override suspend fun write(profileId: String, credentials: SpotifyCredentials) { }
        override suspend fun clear(profileId: String) { }
    }, object : SpotifyAccountGateway {
        override suspend fun exchange(callback: SpotifyCallbackResult.Accepted): SpotifyCredentials = error("unexpected exchange")
        override suspend fun refresh(previous: SpotifyCredentials): SpotifyCredentials = error("unexpected refresh")
        override suspend fun profile(accessToken: String): SpotifyUserProfile = SpotifyUserProfile("test-user", "Conductor", null, null)
        override suspend fun probe(accessToken: String): SpotifyPlaybackProbe = error("unexpected probe")
    })
    @Test fun pagesExpireAndProfilesDoNotShareCache() = runTest {
        var now = 0L; val gateway = Gateway(); val repo = SpotifyLibraryRepository(accounts(), gateway) { now }
        assertEquals("Playlist 0", repo.page("PAPA", 0).items.first()!!.name)
        repo.page("PAPA", 0); assertEquals(listOf(0), gateway.offsets)
        repo.page("RUBEN", 0); assertEquals(listOf(0, 0), gateway.offsets)
        now = 300_000; repo.page("PAPA", 0); assertEquals(listOf(0, 0, 0), gateway.offsets)
    }
    @Test fun cacheRetainsOnlyThreePagesAndPlaybackExpiresInTwoSeconds() = runTest {
        var now = 0L; val gateway = Gateway(); val repo = SpotifyLibraryRepository(accounts(), gateway) { now }
        for (offset in listOf(0,20,40,60,0)) repo.page("PAPA", offset)
        assertEquals(listOf(0,20,40,60,0), gateway.offsets)
        repo.playback("PAPA"); repo.playback("PAPA"); assertEquals(1, gateway.playbackCalls)
        now = 2_000; repo.playback("PAPA"); assertEquals(2, gateway.playbackCalls)
    }
    @Test fun cachedContextNameAvoidsMetadataRequest() = runTest {
        val gateway = Gateway(); val repo = SpotifyLibraryRepository(accounts(), gateway)
        repo.page("PAPA", 0)
        assertEquals("Playlist 0", repo.contextName("PAPA", "0000000000000000000000")); assertEquals(0, gateway.names)
        assertEquals("Outside page", repo.contextName("PAPA", "1111111111111111111111"))
        repo.contextName("PAPA", "1111111111111111111111"); assertEquals(1, gateway.names)
    }
    @Test fun identityChangeRejectsLateDataAndCache() = runTest {
        val account = accounts(); val gateway = Gateway().apply { gate = CompletableDeferred() }; val repo = SpotifyLibraryRepository(account, gateway)
        val read = async { repo.page("PAPA", 0) }; yield(); account.invalidatePending("PAPA"); gateway.gate!!.complete(Unit)
        try { read.await(); fail("old data accepted") } catch (_: CancellationException) { }
        repo.page("PAPA", 0); assertEquals(listOf(0,0), gateway.offsets)
    }
    @Test fun queueCacheIsShortLivedProfileScopedAndRefreshable() = runTest {
        var now=0L; val gateway=Gateway(); val repo=SpotifyLibraryRepository(accounts(),gateway) { now }
        repo.queue("PAPA"); repo.queue("PAPA"); assertEquals(1,gateway.queueCalls)
        repo.queue("RUBEN"); assertEquals(2,gateway.queueCalls)
        now=2000; repo.queue("PAPA"); repo.queue("PAPA",true); assertEquals(4,gateway.queueCalls)
    }
    @Test fun playbackCommandsInvalidateCachedQueueAndPlayback() = runTest {
        val gateway=Gateway(); val repo=SpotifyLibraryRepository(accounts(),gateway)
        repo.queue("PAPA"); repo.playback("PAPA"); repo.skipNext("PAPA")
        repo.queue("PAPA"); repo.playback("PAPA"); assertEquals(2,gateway.queueCalls); assertEquals(2,gateway.playbackCalls)
        repo.play("PAPA","1111111111111111111111"); repo.queue("PAPA"); assertEquals(3,gateway.queueCalls)
    }
    @Test fun lateQueueCannotEnterTheCacheAfterCredentialChange() = runTest {
        val account=accounts(); val gateway=Gateway().apply { queueGate=CompletableDeferred() }
        val repo=SpotifyLibraryRepository(account,gateway)
        val read=async { repo.queue("PAPA") }; yield(); account.invalidatePending("PAPA"); gateway.queueGate!!.complete(Unit)
        try { read.await(); fail("stale queue cached") } catch(_: CancellationException) { }
        repo.queue("PAPA"); assertEquals(2,gateway.queueCalls)
    }
    @Test fun tracksAreCachedByPlaylistPageProfileAndCredentialIdentity() = runTest {
        val account=accounts(); val gateway=Gateway(); val repo=SpotifyLibraryRepository(account,gateway)
        val a="1111111111111111111111"; val b="2222222222222222222222"
        repo.tracks("PAPA",a,0); repo.tracks("PAPA",a,0); repo.tracks("PAPA",a,20)
        repo.tracks("PAPA",b,0); repo.tracks("RUBEN",a,0)
        assertEquals(listOf(a to 0,a to 20,b to 0,a to 0),gateway.trackReads)
        account.invalidatePending("PAPA"); repo.tracks("PAPA",a,0)
        assertEquals(5,gateway.trackReads.size)
    }
    @Test fun lateTrackPageIsRejectedAndPlayPreservesAbsolutePosition() = runTest {
        val account=accounts(); val gateway=Gateway().apply { trackGate=CompletableDeferred() }
        val repo=SpotifyLibraryRepository(account,gateway); val id="1111111111111111111111"
        val read=async { repo.tracks("PAPA",id,0) }; yield(); account.invalidatePending("PAPA")
        gateway.trackGate!!.complete(Unit)
        try { read.await(); fail("old tracks accepted") } catch(_: CancellationException) { }
        repo.playTrack("PAPA",id,23); assertEquals(listOf(id to 23),gateway.trackPlays)
    }

    @Test fun stalePlaybackAndQueueInFlightDoNotOverwriteCacheAfterSkipNext() = runTest {
        val account = accounts()
        val gateway = Gateway().apply {
            playbackGate = CompletableDeferred()
            queueGate = CompletableDeferred()
        }
        val repo = SpotifyLibraryRepository(account, gateway)
        val stalePlayback = async { repo.playback("PAPA") }
        val staleQueue = async { repo.queue("PAPA") }
        yield()
        repo.skipNext("PAPA")
        gateway.context = SpotifyPlaybackContext(true, true, "1111111111111111111111")
        gateway.queueValue = SpotifyQueue(SpotifyQueueItem("Nueva", "Artista"), emptyList())
        gateway.playbackGate!!.complete(Unit)
        gateway.queueGate!!.complete(Unit)
        stalePlayback.await()
        staleQueue.await()
        assertEquals("1111111111111111111111", repo.playback("PAPA").playlistId)
        assertEquals("Nueva", repo.queue("PAPA").current?.title)
        assertEquals(2, gateway.playbackCalls)
        assertEquals(2, gateway.queueCalls)
    }
}
