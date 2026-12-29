package com.ruben.launcherruby.features.spotify

import android.content.Context
import android.os.SystemClock
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.features.spotify.data.*
import com.ruben.launcherruby.features.spotify.auth.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Lazy application-only composition. Construction starts no work. */
internal class SpotifyServices private constructor(context: Context) {
    private val appContext = context.applicationContext
    private val cleanupScope = CoroutineScope(SupervisorJob() + DispatcherProvider.storage)
    private val libraryDelegate: Lazy<SpotifyLibraryRepository> = lazy { SpotifyLibraryRepository(accounts, SpotifyApiClient(), nowMs = SystemClock::elapsedRealtime) }
    private val artworkLock = Any()
    private val artworkDelegate = lazy { SpotifyArtworkLoader(appContext) }
    val artwork: SpotifyArtworkLoader get() = synchronized(artworkLock) { artworkDelegate.value }
    val accounts: SpotifyAccountRepository = SpotifyAccountRepository(AndroidSpotifyCredentialStore(appContext), SpotifyTokenGateway(), nowElapsedMs = SystemClock::elapsedRealtime, onInvalidated = { profile ->
        if (libraryDelegate.isInitialized()) libraryDelegate.value.invalidate(profile)
        val initialized = synchronized(artworkLock) { artworkDelegate.isInitialized() }
        if (initialized) {
            synchronized(artworkLock) { artworkDelegate.value.invalidate(profile) }
        } else {
            cleanupScope.launch { SpotifyArtworkLoader.deleteProfileDiskDir(appContext, profile) }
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
