package com.ruben.launcherruby.features.music

import android.media.session.PlaybackState

internal data class MusicAppProfile(
    val esRadio: Boolean = false,
    val nombreMostrable: String? = null,
    val ignorarDuracion: Boolean = false,
    val estadosReproduciendo: Set<Int> = setOf(PlaybackState.STATE_PLAYING),
    val usaSkipParaEmisora: Boolean = false,
    val esRadioNativa: Boolean = false
)
