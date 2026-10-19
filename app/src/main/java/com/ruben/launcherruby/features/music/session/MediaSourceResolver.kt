package com.ruben.launcherruby.features.music.session

import com.ruben.launcherruby.hardware.apps.JancarAppCatalog
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog

/** Classifies OEM proxy sessions using the authoritative IMedia source. */
object MediaSourceResolver {

    enum class Source { NATIVE_RADIO, NATIVE_BLUETOOTH, NATIVE_LOCAL, STANDARD }

    data class Input(
        val radioSourceActive: Boolean,
        val bluetoothSourceActive: Boolean,
        val nativeRadioPackage: Boolean,
        val nativeBluetoothPackage: Boolean,
        val oemProxyPackage: Boolean,
        val localMusicSourceActive: Boolean = false,
        val hasController: Boolean = true
    )

    fun input(mediaSource: Int, controllerPackage: String?): Input = Input(
        radioSourceActive = MediaSourceCatalog.isRadioSource(mediaSource),
        bluetoothSourceActive = MediaSourceCatalog.isBluetoothMusicSource(mediaSource),
        nativeRadioPackage = JancarAppCatalog.isNativeRadioPackage(controllerPackage),
        nativeBluetoothPackage = JancarAppCatalog.isNativeBluetoothSourcePackage(controllerPackage),
        oemProxyPackage = JancarAppCatalog.isOemProxySourcePackage(controllerPackage),
        localMusicSourceActive = mediaSource == MediaSourceCatalog.SOURCE_MUSIC,
        hasController = controllerPackage != null
    )

    fun resolve(input: Input): Source = when {
        input.localMusicSourceActive && (!input.hasController || input.oemProxyPackage) ->
            Source.NATIVE_LOCAL
        input.radioSourceActive && (!input.hasController || input.nativeRadioPackage || input.oemProxyPackage) ->
            Source.NATIVE_RADIO
        input.bluetoothSourceActive && (!input.hasController || input.nativeBluetoothPackage || input.oemProxyPackage) ->
            Source.NATIVE_BLUETOOTH
        else -> Source.STANDARD
    }
}
