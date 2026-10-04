package com.ruben.launcherruby.features.music

import android.media.session.PlaybackState
import com.ruben.launcherruby.features.music.session.MediaSourceResolver

internal data class MusicSessionPackageResolution(
    val persistentPackage: String?,
    val visualPackage: String
)

/** Source rules and per-manager active-profile cache. Confined to the manager's Main thread. */
internal class MusicSourceProfileResolver {
    private var cachedProfile: MusicAppProfile? = null
    private var profileResolved = false

    fun currentProfile(hasSession: Boolean, resolve: () -> MusicAppProfile?): MusicAppProfile? {
        if (profileResolved) return cachedProfile
        if (!hasSession) return null
        return resolve().also {
            cachedProfile = it
            profileResolved = true
        }
    }

    fun invalidateProfileCache() {
        cachedProfile = null
        profileResolved = false
    }

    fun sourceName(
        source: MediaSourceResolver.Source,
        stationName: () -> String,
        applicationName: () -> String
    ): String = if (source == MediaSourceResolver.Source.NATIVE_RADIO) {
        stationName().trim().ifBlank { RADIO_SOURCE_NAME }
    } else applicationName()

    fun source(input: MediaSourceResolver.Input): MediaSourceResolver.Source =
        MediaSourceResolver.resolve(input)

    fun profile(
        packageName: String,
        source: MediaSourceResolver.Source,
        genericRadioDetected: () -> Boolean
    ): MusicAppProfile? {
        if (source == MediaSourceResolver.Source.NATIVE_RADIO) return PROXY_RADIO_PROFILE
        FALLBACK_PROFILES[packageName]?.let { return it }
        return if (genericRadioDetected()) GENERIC_RADIO_PROFILE else null
    }

    fun fallbackProfile(packageName: String): MusicAppProfile? = FALLBACK_PROFILES[packageName]

    fun resolvePackages(
        controllerPackage: String,
        source: MediaSourceResolver.Source,
        preferredPackage: String?,
        preferredPackageIsNativeRadio: Boolean,
        preferredNativeRadioPackage: () -> String?
    ): MusicSessionPackageResolution {
        val persistent = if (source == MediaSourceResolver.Source.NATIVE_RADIO) {
            preferredPackage.takeIf { preferredPackageIsNativeRadio }
                ?: preferredNativeRadioPackage()
        } else {
            controllerPackage
        }
        return MusicSessionPackageResolution(
            persistentPackage = persistent,
            visualPackage = persistent ?: controllerPackage
        )
    }

    private companion object {
        const val RADIO_SOURCE_NAME = "Radio"

        val RADIO_STATES = setOf(
            PlaybackState.STATE_PLAYING,
            PlaybackState.STATE_BUFFERING
        )
        val GENERIC_RADIO_PROFILE = MusicAppProfile(
            esRadio = true,
            ignorarDuracion = true,
            estadosReproduciendo = RADIO_STATES,
            usaSkipParaEmisora = true
        )
        val PROXY_RADIO_PROFILE = MusicAppProfile(
            esRadio = true,
            nombreMostrable = RADIO_SOURCE_NAME,
            ignorarDuracion = true,
            estadosReproduciendo = RADIO_STATES,
            usaSkipParaEmisora = true,
            esRadioNativa = true
        )
        val FALLBACK_PROFILES = mapOf(
            "com.android.car.radio" to radio("Radio FM", skip = false, native = true),
            "fm.rockfm.radio" to radio("Rock FM"),
            "com.ivoox.app.android" to radio("iVoox"),
            "es.cope.android" to radio("COPE"),
            "com.onda.android" to radio("Onda Cero"),
            "es.cadenaser.android" to radio("Cadena SER"),
            "com.mytuner.radio" to radio("myTuner Radio"),
            "com.ilv.vradio" to radio("VRadio"),
            "com.radio.fmradio" to radio("FM Radio", skip = false, native = true),
            "com.jancar.radio" to radio(RADIO_SOURCE_NAME, skip = false, native = true),
            "com.xyauto.radio" to radio(RADIO_SOURCE_NAME, skip = false, native = true)
        )

        fun radio(
            name: String,
            skip: Boolean = true,
            native: Boolean = false
        ) = MusicAppProfile(
            esRadio = true,
            nombreMostrable = name,
            ignorarDuracion = true,
            estadosReproduciendo = RADIO_STATES,
            usaSkipParaEmisora = skip,
            esRadioNativa = native
        )
    }
}
