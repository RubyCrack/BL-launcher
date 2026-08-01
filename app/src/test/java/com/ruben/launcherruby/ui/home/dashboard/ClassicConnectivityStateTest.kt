package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.features.maps.location.GnssFixQuality
import org.junit.Assert.assertEquals
import org.junit.Test

class ClassicConnectivityStateTest {

    @Test
    fun wifiRssiMapsToGlanceableLevels() {
        assertEquals(ClassicSignalLevel.EXCELLENT, ClassicConnectivityState.wifiLevel(-48))
        assertEquals(ClassicSignalLevel.GOOD, ClassicConnectivityState.wifiLevel(-62))
        assertEquals(ClassicSignalLevel.WEAK, ClassicConnectivityState.wifiLevel(-78))
        assertEquals(ClassicSignalLevel.NONE, ClassicConnectivityState.wifiLevel(null))
        assertEquals(ClassicSignalLevel.EXCELLENT, ClassicConnectivityState.wifiLevel(-55))
        assertEquals(ClassicSignalLevel.GOOD, ClassicConnectivityState.wifiLevel(-56))
        assertEquals(ClassicSignalLevel.GOOD, ClassicConnectivityState.wifiLevel(-67))
        assertEquals(ClassicSignalLevel.WEAK, ClassicConnectivityState.wifiLevel(-68))
    }

    @Test
    fun gpsQualityIncludesFixAndAccuracy() {
        assertEquals("Sin fix", ClassicConnectivityState.gpsLabel(null, null))
        assertEquals("Debil", ClassicConnectivityState.gpsLabel(GnssFixQuality.WEAK, 42f))
        assertEquals("Buena", ClassicConnectivityState.gpsLabel(GnssFixQuality.LOCKED, 24f))
        assertEquals("Excelente", ClassicConnectivityState.gpsLabel(GnssFixQuality.LOCKED, 6f))
        assertEquals("Excelente", ClassicConnectivityState.gpsLabel(GnssFixQuality.LOCKED, 10f))
        assertEquals("Buena", ClassicConnectivityState.gpsLabel(GnssFixQuality.LOCKED, 10.1f))
    }

    @Test
    fun searchingGpsUsesNoFixLabel() {
        assertEquals("Sin fix", ClassicConnectivityState.gpsLabel(GnssFixQuality.SEARCHING, 6f))
    }
}
