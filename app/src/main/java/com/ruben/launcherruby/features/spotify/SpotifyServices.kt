package com.ruben.launcherruby.features.spotify

import android.content.Context
import android.os.SystemClock
import com.ruben.launcherruby.features.spotify.data.*
import com.ruben.launcherruby.features.spotify.auth.*
import java.util.concurrent.atomic.AtomicBoolean

/** Lazy application-only composition. Construction starts no work. */
internal class SpotifyServices private constructor(context: Context) {
    private val libraryDelegate: Lazy<SpotifyLibraryRepository> = lazy { SpotifyLibraryRepository(accounts, SpotifyApiClient(), nowMs = SystemClock::elapsedRealtime) }
    private val artworkLock = Any()
    private val pendingArtworkDiskPurge = AtomicBoolean(false)
    private val artworkDelegate = lazy { SpotifyArtworkLoader(context, initialPurgeDisk = pendingArtworkDiskPurge.getAndSet(false)) }
    val artwork: SpotifyArtworkLoader get() = synchronized(artworkLock) { artworkDelegate.value }
    val accounts: SpotifyAccountRepository = SpotifyAccountRepository(AndroidSpotifyCredentialStore(context), SpotifyTokenGateway(), nowElapsedMs = SystemClock::elapsedRealtime, onInvalidated = { profile ->
        if (libraryDelegate.isInitialized()) libraryDelegate.value.invalidate(profile)
        synchronized(artworkLock) {
            if (artworkDelegate.isInitialized()) artworkDelegate.value.invalidate(profile) else pendingArtworkDiskPurge.set(true)
        }
    })
    val library: SpotifyLibraryRepository get() = libraryDelegate.value
    fun trimArtworkMemory() { if (artworkDelegate.isInitialized()) artworkDelegate.value.trimMemory() }
    companion object {
        @Volatile private var instance: SpotifyServices? = null
        fun get(context: Context): SpotifyServices = instance ?: synchronized(this) {
            instance ?: SpotifyServices(context.applicationContext).also { instance = it }
        }
        fun trimArtworkMemoryIfInitialized() { instance?.trimArtworkMemory() }
    }
}
