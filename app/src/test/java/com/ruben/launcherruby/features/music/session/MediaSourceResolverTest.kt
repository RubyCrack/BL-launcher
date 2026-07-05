package com.ruben.launcherruby.features.music.session

import org.junit.Assert.assertEquals
import org.junit.Test

class MediaSourceResolverTest {

    @Test fun radioSource_withOemProxy_resolvesNativeRadio() {
        assertEquals(
            MediaSourceResolver.Source.NATIVE_RADIO,
            MediaSourceResolver.resolve(input(radio = true, proxy = true))
        )
    }

    @Test fun bluetoothSource_withNativeBluetoothPackage_resolvesNativeBluetooth() {
        assertEquals(
            MediaSourceResolver.Source.NATIVE_BLUETOOTH,
            MediaSourceResolver.resolve(input(bluetooth = true, nativeBluetooth = true))
        )
    }

    @Test fun packageWithoutMatchingAuthoritativeSource_remainsStandard() {
        assertEquals(
            MediaSourceResolver.Source.STANDARD,
            MediaSourceResolver.resolve(input(nativeRadio = true))
        )
    }

    private fun input(
        radio: Boolean = false,
        bluetooth: Boolean = false,
        nativeRadio: Boolean = false,
        nativeBluetooth: Boolean = false,
        proxy: Boolean = false
    ) = MediaSourceResolver.Input(
        radioSourceActive = radio,
        bluetoothSourceActive = bluetooth,
        nativeRadioPackage = nativeRadio,
        nativeBluetoothPackage = nativeBluetooth,
        oemProxyPackage = proxy
    )
}
