package com.ruben.launcherruby.features.music.session

/** Classifies OEM proxy sessions using the authoritative IMedia source. */
object MediaSourceResolver {

    enum class Source { NATIVE_RADIO, NATIVE_BLUETOOTH, STANDARD }

    data class Input(
        val radioSourceActive: Boolean,
        val bluetoothSourceActive: Boolean,
        val nativeRadioPackage: Boolean,
        val nativeBluetoothPackage: Boolean,
        val oemProxyPackage: Boolean
    )

    fun resolve(input: Input): Source = when {
        input.radioSourceActive && (input.nativeRadioPackage || input.oemProxyPackage) ->
            Source.NATIVE_RADIO
        input.bluetoothSourceActive && (input.nativeBluetoothPackage || input.oemProxyPackage) ->
            Source.NATIVE_BLUETOOTH
        else -> Source.STANDARD
    }
}
