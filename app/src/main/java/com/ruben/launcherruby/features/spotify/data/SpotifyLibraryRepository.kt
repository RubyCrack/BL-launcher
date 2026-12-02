package com.ruben.launcherruby.features.spotify.data

import com.ruben.launcherruby.features.spotify.auth.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Memory-only cache, keyed by profile and credential identity; no owned work. */
internal class SpotifyLibraryRepository(
    private val accounts: SpotifyAccountRepository,
    private val gateway: SpotifyLibraryGateway,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000 }
) {
    private class Entry<T>(val value: T, val at: Long)
    private class Cache(val generation: Long) {
        val pages = LinkedHashMap<Int, Entry<SpotifyPlaylistPage>>()
        var playback: Entry<SpotifyPlaybackContext>? = null
        var name: Pair<String, Entry<String?>>? = null
        var queue: Entry<SpotifyQueue>? = null
        val tracks = LinkedHashMap<Pair<String,Int>,Entry<SpotifyTrackPage>>()
        var playbackEpoch = 0L
    }
    private val lock = Any()
    private val caches = mutableMapOf<String, Cache>()
    private val reads = Semaphore(2)
    private val readScopes = SpotifyConfig.READ_SCOPE_SET
    private fun cache(profile: String): Cache {
        val generation = accounts.generation(profile)
        return caches[profile]?.takeIf { it.generation == generation } ?: Cache(generation).also { caches[profile] = it }
    }
    private fun <T> fresh(entry: Entry<T>?, ttl: Long): Boolean = entry != null && nowMs() - entry.at in 0 until ttl
    fun invalidate(profileId: String) { synchronized(lock) { caches.remove(profileId) } }
    suspend fun page(profileId: String, offset: Int, force: Boolean = false): SpotifyPlaylistPage {
        require(offset in 0..100_000 && offset % 20 == 0)
        synchronized(lock) { cache(profileId).pages[offset]?.takeIf { !force && fresh(it, 300_000) }?.let { return it.value } }
        val generation = accounts.generation(profileId)
        val result = reads.withPermit { accounts.withAccessToken(profileId, readScopes) { gateway.playlists(it, offset) } }
        synchronized(lock) {
            checkIdentity(profileId, generation)
            val pages = cache(profileId).pages
            pages.remove(offset); pages[offset] = Entry(result, nowMs())
            while (pages.size > 3) pages.remove(pages.keys.first())
        }
        return result
    }
    suspend fun playback(profileId: String, force: Boolean = false): SpotifyPlaybackContext {
        val epoch = synchronized(lock) {
            val cached = cache(profileId)
            cached.playback?.takeIf { !force && fresh(it, 2_000) }?.let { return it.value }
            cached.playbackEpoch
        }
        val generation = accounts.generation(profileId)
        val result = reads.withPermit { accounts.withAccessToken(profileId, readScopes, gateway::playback) }
        synchronized(lock) {
            checkIdentity(profileId, generation)
            val cached = cache(profileId)
            if (cached.playbackEpoch == epoch) cached.playback = Entry(result, nowMs())
        }
        return result
    }
    suspend fun contextName(profileId: String, playlistId: String): String? {
        synchronized(lock) {
            val cache = cache(profileId)
            cache.pages.values.filter { fresh(it, 300_000) }.flatMap { it.value.items }.filterNotNull()
                .firstOrNull { it.id == playlistId }?.let { return it.name }
            cache.name?.takeIf { it.first == playlistId && fresh(it.second, 300_000) }?.let { return it.second.value }
        }
        val generation = accounts.generation(profileId)
        val result = try { reads.withPermit { accounts.withAccessToken(profileId, readScopes) { gateway.playlistName(it, playlistId) } } }
            catch (e: SpotifyRequestException) { if (e.failure in setOf(SpotifyFailure.FORBIDDEN, SpotifyFailure.NOT_FOUND)) null else throw e }
        synchronized(lock) { checkIdentity(profileId, generation); cache(profileId).name = playlistId to Entry(result, nowMs()) }
        return result
    }
    suspend fun play(profileId: String, playlistId: String) {
        accounts.withAccessToken(profileId, setOf(SpotifyConfig.PLAYBACK_SCOPE)) { gateway.play(it, playlistId) }
        invalidatePlayback(profileId)
    }
    suspend fun queue(profileId: String, force: Boolean = false): SpotifyQueue {
        val epoch = synchronized(lock) {
            val cached = cache(profileId)
            cached.queue?.takeIf { !force && fresh(it,2_000) }?.let { return it.value }
            cached.playbackEpoch
        }
        val generation=accounts.generation(profileId)
        val result=reads.withPermit { accounts.withAccessToken(profileId,
            setOf("user-read-currently-playing","user-read-playback-state"),gateway::queue) }
        synchronized(lock) {
            checkIdentity(profileId,generation)
            val cached=cache(profileId)
            if (cached.playbackEpoch == epoch) cached.queue=Entry(result,nowMs())
        }
        return result
    }
    suspend fun skipNext(profileId: String) {
        accounts.withAccessToken(profileId,setOf(SpotifyConfig.PLAYBACK_SCOPE),gateway::skipNext)
        invalidatePlayback(profileId)
    }
    suspend fun tracks(profileId: String, playlistId: String, offset: Int, force: Boolean = false): SpotifyTrackPage {
        require(offset in 0..100_000 && offset%20==0)
        val key=playlistId to offset
        synchronized(lock) { cache(profileId).tracks[key]?.takeIf { !force && fresh(it,300_000) }?.let { return it.value } }
        val generation=accounts.generation(profileId)
        val result=reads.withPermit { accounts.withAccessToken(profileId,readScopes) { gateway.tracks(it,playlistId,offset) } }
        synchronized(lock) {
            checkIdentity(profileId,generation)
            val pages=cache(profileId).tracks
            pages.remove(key); pages[key]=Entry(result,nowMs())
            while(pages.size>3) pages.remove(pages.keys.first())
        }
        return result
    }
    suspend fun playTrack(profileId: String, playlistId: String, position: Int) {
        accounts.withAccessToken(profileId,setOf(SpotifyConfig.PLAYBACK_SCOPE)) { gateway.playTrack(it,playlistId,position) }
        invalidatePlayback(profileId)
    }
    private fun invalidatePlayback(profileId: String) {
        synchronized(lock) { cache(profileId).apply { playback=null; queue=null; playbackEpoch++ } }
    }
    private fun checkIdentity(profile: String, expected: Long) {
        if (accounts.generation(profile) != expected) throw CancellationException("Spotify identity changed")
    }
}
