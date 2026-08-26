package com.ruben.launcherruby.features.music

import android.media.session.PlaybackState
import com.ruben.launcherruby.features.music.session.MediaSourceResolver

internal class MusicSourceProfileResolver {
    fun source(input: MediaSourceResolver.Input): MediaSourceResolver.Source =
        MediaSourceResolver.resolve(input)

    fun profile(
        packageName: String,
        source: MediaSourceResolver.Source,
        genericRadioDetected: () -> Boolean
    ): MusicAppProfile? = when {
        source == MediaSourceResolver.Source.NATIVE_RADIO -> PROXY_RADIO_PROFILE
        FALLBACK_PROFILES.containsKey(packageName) -> FALLBACK_PROFILES[packageName]
        genericRadioDetected() -> GENERIC_RADIO_PROFILE
        else -> null
    }

    fun fallbackProfile(packageName: String): MusicAppProfile? = FALLBACK_PROFILES[packageName]

    fun persistentPackage(
        controllerPackage: String,
        source: MediaSourceResolver.Source,
        preferredPackage: String?,
        preferredPackageIsNativeRadio: Boolean,
        preferredNativeRadioPackage: () -> String?
    ): String? {
        if (source != MediaSourceResolver.Source.NATIVE_RADIO) return controllerPackage
        return preferredPackage.takeIf { preferredPackageIsNativeRadio }
            ?: preferredNativeRadioPackage()
    }

    fun visualPackage(
        controllerPackage: String,
        source: MediaSourceResolver.Source,
        preferredPackage: String?,
        preferredPackageIsNativeRadio: Boolean,
        preferredNativeRadioPackage: () -> String?
    ): String = persistentPackage(
        controllerPackage = controllerPackage,
        source = source,
        preferredPackage = preferredPackage,
        preferredPackageIsNativeRadio = preferredPackageIsNativeRadio,
        preferredNativeRadioPackage = preferredNativeRadioPackage
    ) ?: controllerPackage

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
