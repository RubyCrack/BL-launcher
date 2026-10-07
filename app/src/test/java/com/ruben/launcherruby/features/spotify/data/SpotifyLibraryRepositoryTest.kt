package com.ruben.launcherruby.features.spotify.data

import com.ruben.launcherruby.features.spotify.auth.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SpotifyLibraryRepositoryTest {
    internal class Gateway : SpotifyLibraryGateway {
        val offsets = mutableListOf<Int>(); var playbackCalls = 0; var names = 0; var plays = 0
        var gate: CompletableDeferred<Unit>? = null
        var failure: SpotifyRequestException? = null
        var context = SpotifyPlaybackContext(true, true, null)
        var playbackFailure: SpotifyRequestException? = null
        var nameFailure: SpotifyRequestException? = null
        var playGate: CompletableDeferred<Unit>? = null
        override suspend fun playlists(accessToken: String, offset: Int): SpotifyPlaylistPage {
            offsets += offset; gate?.await(); failure?.let { throw it }
            return SpotifyPlaylistPage(offset, 100, (offset until offset + 20).map { SpotifyPlaylist(it.toString().padStart(22, '0'), "Playlist $it") }, offset < 80)
        }
        override suspend fun playback(accessToken: String): SpotifyPlaybackContext { playbackCalls++; playbackFailure?.let { throw it }; return context }
        override suspend fun playlistName(accessToken: String, playlistId: String): String { names++; nameFailure?.let { throw it }; return "Outside page" }
        override suspend fun play(accessToken: String, playlistId: String) { plays++; playGate?.await() }
    }
    internal fun accounts(scopes: String = SpotifyConfig.SCOPES, connected: Boolean = true): SpotifyAccountRepository = SpotifyAccountRepository(object : SpotifyCredentialStore {
        override suspend fun read(profileId: String) = if (connected) SpotifyCredentials("fake", "refresh", scopes.split(' ').toSet(), Long.MAX_VALUE) else null
        override suspend fun write(profileId: String, credentials: SpotifyCredentials) { }
        override suspend fun clear(profileId: String) { }
    }, object : SpotifyAccountGateway {
        override suspend fun exchange(callback: SpotifyCallbackResult.Accepted): SpotifyCredentials = error("unexpected exchange")
        override suspend fun refresh(previous: SpotifyCredentials): SpotifyCredentials = error("unexpected refresh")
        override suspend fun probe(accessToken: String): SpotifyPlaybackProbe = error("unexpected probe")
    })
    @Test fun pagesExpireAndProfilesDoNotShareCache() = runBlocking {
        var now = 0L; val gateway = Gateway(); val repo = SpotifyLibraryRepository(accounts(), gateway) { now }
        assertEquals("Playlist 0", repo.page("PAPA", 0).items.first()!!.name)
        repo.page("PAPA", 0); assertEquals(listOf(0), gateway.offsets)
        repo.page("RUBEN", 0); assertEquals(listOf(0, 0), gateway.offsets)
        now = 300_000; repo.page("PAPA", 0); assertEquals(listOf(0, 0, 0), gateway.offsets)
    }
    @Test fun cacheRetainsOnlyThreePagesAndPlaybackExpiresInTwoSeconds() = runBlocking {
        var now = 0L; val gateway = Gateway(); val repo = SpotifyLibraryRepository(accounts(), gateway) { now }
        for (offset in listOf(0,20,40,60,0)) repo.page("PAPA", offset)
        assertEquals(listOf(0,20,40,60,0), gateway.offsets)
        repo.playback("PAPA"); repo.playback("PAPA"); assertEquals(1, gateway.playbackCalls)
        now = 2_000; repo.playback("PAPA"); assertEquals(2, gateway.playbackCalls)
    }
    @Test fun cachedContextNameAvoidsMetadataRequest() = runBlocking {
        val gateway = Gateway(); val repo = SpotifyLibraryRepository(accounts(), gateway)
        repo.page("PAPA", 0)
        assertEquals("Playlist 0", repo.contextName("PAPA", "0000000000000000000000")); assertEquals(0, gateway.names)
        assertEquals("Outside page", repo.contextName("PAPA", "1111111111111111111111"))
        repo.contextName("PAPA", "1111111111111111111111"); assertEquals(1, gateway.names)
    }
    @Test fun identityChangeRejectsLateDataAndCache() = runBlocking {
        val account = accounts(); val gateway = Gateway().apply { gate = CompletableDeferred() }; val repo = SpotifyLibraryRepository(account, gateway)
        val read = async { repo.page("PAPA", 0) }; yield(); account.invalidatePending("PAPA"); gateway.gate!!.complete(Unit)
        try { read.await(); fail("old data accepted") } catch (_: CancellationException) { }
        repo.page("PAPA", 0); assertEquals(listOf(0,0), gateway.offsets)
    }
}
