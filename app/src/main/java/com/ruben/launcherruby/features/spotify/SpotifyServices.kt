package com.ruben.launcherruby.features.spotify

import android.content.Context
import com.ruben.launcherruby.features.spotify.auth.*

/** Lazy application-only composition. Construction starts no work. */
internal class SpotifyServices private constructor(context: Context) {
    val accounts = SpotifyAccountRepository(AndroidSpotifyCredentialStore(context), SpotifyTokenGateway())
    companion object {
        @Volatile private var instance: SpotifyServices? = null
        fun get(context: Context): SpotifyServices = instance ?: synchronized(this) {
            instance ?: SpotifyServices(context.applicationContext).also { instance = it }
        }
    }
}
