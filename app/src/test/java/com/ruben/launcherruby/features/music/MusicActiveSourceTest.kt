package com.ruben.launcherruby.features.music

import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.SOURCE_RADIO
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.SOURCE_MUSIC
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.SOURCE_BT_MUSIC
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog.SOURCE_NONE
import org.junit.Assert.*
import org.junit.Test

class MusicActiveSourceTest {
    @Test fun confirmedRadioWithoutAnInstalledPackageDoesNotBorrowAnUnrelatedPreference() {
        val result = MusicSourceProfileResolver().activeSource(SOURCE_RADIO, null, "com.spotify.music", null) { null }
        assertTrue(result.nativeRadio)
        assertNull(result.packageName)
    }
    private val resolver = MusicSourceProfileResolver()
    private val nativeRadio = MusicAppProfile(esRadio = true, esRadioNativa = true)

    @Test fun localOemSelectionAgreesForPackageAndRadioClassification() {
        for (controller in listOf(null, "com.jancar.services", "com.jancar.music")) {
            val result = resolver.activeSource(SOURCE_MUSIC, controller, "com.jancar.radio", nativeRadio) {
                error("Local music does not resolve an FM app")
            }
            assertEquals("com.jancar.music", result.packageName)
            assertFalse(result.nativeRadio)
            assertFalse(result.radio)
        }
    }

    @Test fun independentMediaSessionIsNotReplacedByTheOemSource() {
        for (source in listOf(SOURCE_RADIO, SOURCE_MUSIC, SOURCE_BT_MUSIC)) {
            val result = resolver.activeSource(source, "com.spotify.music", "com.jancar.radio", null) {
                error("Independent session does not resolve an FM app")
            }
            assertEquals("com.spotify.music", result.packageName)
            assertFalse(result.radio)
        }
    }

    @Test fun nativeRadioKeepsItsPreferredPackageAndLazyFallback() {
        val preferred = resolver.activeSource(SOURCE_RADIO, "com.jancar.services", "com.jancar.radio", nativeRadio) {
            error("Preferred FM app is already known")
        }
        assertEquals("com.jancar.radio", preferred.packageName)
        assertTrue(preferred.nativeRadio)
        assertTrue(preferred.radio)
        val fallback = resolver.activeSource(SOURCE_RADIO, null, "com.spotify.music", null) { "com.xyauto.radio" }
        assertEquals("com.xyauto.radio", fallback.packageName)
        assertTrue(fallback.nativeRadio)
    }

    @Test fun dormantBluetoothProxyDoesNotReplaceThePreferredRadio() {
        val result = resolver.activeSource(SOURCE_NONE, "com.jancar.bluetooth", "com.jancar.radio", null) { null }
        assertEquals("com.jancar.radio", result.packageName)
        assertTrue(result.radio)
        assertFalse(result.nativeRadio)
        val bluetooth = resolver.activeSource(SOURCE_BT_MUSIC, "com.jancar.bluetooth", "com.jancar.radio", null) { null }
        assertEquals("com.jancar.bluetooth", bluetooth.packageName)
        assertFalse(bluetooth.radio)
    }

    @Test fun absentSessionKeepsBluetoothFallbackAndUnrelatedPreferences() {
        val bluetooth = resolver.activeSource(SOURCE_BT_MUSIC, null, "com.jancar.radio", null) { null }
        assertEquals("com.jancar.bluetooth", bluetooth.packageName)
        assertFalse(bluetooth.radio)
        val inactive = resolver.activeSource(SOURCE_NONE, null, "com.spotify.music", null) { null }
        assertEquals("com.spotify.music", inactive.packageName)
        assertFalse(inactive.radio)
    }

    @Test fun thirdPartyRadioRemainsRadioWithStandardTransport() {
        val result = resolver.activeSource(SOURCE_NONE, "fm.rockfm.radio", null,
            MusicAppProfile(esRadio = true, usaSkipParaEmisora = true)) { null }
        assertEquals("fm.rockfm.radio", result.packageName)
        assertTrue(result.radio)
        assertFalse(result.nativeRadio)
    }

    @Test fun classifyingRadioDoesNotQueryTheInstalledAppFallback() {
        var lookups = 0
        val result = resolver.activeSource(SOURCE_RADIO, null, null, null) {
            lookups++
            "com.jancar.radio"
        }
        assertTrue(result.nativeRadio)
        assertTrue(result.radio)
        assertEquals(0, lookups)
        assertEquals("com.jancar.radio", result.packageName)
        assertEquals(1, lookups)
    }
}
