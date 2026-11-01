package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.features.maps.location.GnssFixQuality
import com.ruben.launcherruby.features.maps.location.GnssSignalSnapshot
import com.ruben.launcherruby.ui.home.map.HomeGpsStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ClassicConnectivityStateTest {
    private val locked = GnssSignalSnapshot(GnssFixQuality.LOCKED, 7, 35f)
    private val noFix = ClassicConnectionRow("GPS", "Sin fix", ClassicSignalLevel.NONE)

    @Test fun wifiRssiMapsToGlanceableLevels() {
        assertEquals(ClassicSignalLevel.EXCELLENT, ClassicConnectivityState.wifiLevel(-48))
        assertEquals(ClassicSignalLevel.GOOD, ClassicConnectivityState.wifiLevel(-62))
        assertEquals(ClassicSignalLevel.WEAK, ClassicConnectivityState.wifiLevel(-78))
        assertEquals(ClassicSignalLevel.NONE, ClassicConnectivityState.wifiLevel(null))
        assertEquals(ClassicSignalLevel.EXCELLENT, ClassicConnectivityState.wifiLevel(-55))
        assertEquals(ClassicSignalLevel.GOOD, ClassicConnectivityState.wifiLevel(-56))
        assertEquals(ClassicSignalLevel.GOOD, ClassicConnectivityState.wifiLevel(-67))
        assertEquals(ClassicSignalLevel.WEAK, ClassicConnectivityState.wifiLevel(-68))
    }

    @Test fun staleFixDropsQualitySatellitesAndAccuracy() {
        assertEquals(noFix, ClassicConnectivityState.gpsRow(HomeGpsStatus.STALE, locked, 5f))
    }

    @Test fun inactiveSessionDoesNotReuseTheLastFix() {
        assertEquals(noFix, ClassicConnectivityState.gpsRow(HomeGpsStatus.INACTIVE, locked, 5f))
    }

    @Test fun disabledGpsCannotAdvertiseAValidFix() {
        assertEquals(ClassicConnectionRow("GPS", "Desactivado", ClassicSignalLevel.NONE),
            ClassicConnectivityState.gpsRow(HomeGpsStatus.DISABLED, locked, 5f))
    }

    @Test fun waitingForGpsDoesNotAdvertiseThePreviousSession() {
        assertEquals(noFix, ClassicConnectivityState.gpsRow(HomeGpsStatus.WAITING, locked, 5f))
    }

    @Test fun freshAccurateLockIncludesCurrentMetrics() {
        assertEquals(ClassicConnectionRow("GPS", "Excelente | 7 sat | 5 m", ClassicSignalLevel.EXCELLENT),
            ClassicConnectivityState.gpsRow(HomeGpsStatus.FRESH, locked, 5f))
    }

    @Test fun losingFreshnessAndRecoveringRestoresOnlyCurrentMetrics() {
        assertEquals(noFix, ClassicConnectivityState.gpsRow(HomeGpsStatus.STALE, locked, 5f))
        assertEquals(ClassicConnectionRow("GPS", "Buena | 7 sat | 24 m", ClassicSignalLevel.GOOD),
            ClassicConnectivityState.gpsRow(HomeGpsStatus.FRESH, locked, 24f))
    }

    @Test fun freshButSearchingOmitsAllFixMetrics() {
        assertEquals(noFix, ClassicConnectivityState.gpsRow(HomeGpsStatus.FRESH,
            locked.copy(quality = GnssFixQuality.SEARCHING), 5f))
    }

    @Test fun freshWithoutGnssQualityDoesNotInventALock() {
        assertEquals(noFix, ClassicConnectivityState.gpsRow(HomeGpsStatus.FRESH, GnssSignalSnapshot(), 5f))
    }

    @Test fun weakFixKeepsItsOwnLevelEvenWithGoodAccuracy() {
        assertEquals(ClassicConnectionRow("GPS", "Debil | 4 sat | 5 m", ClassicSignalLevel.WEAK),
            ClassicConnectivityState.gpsRow(HomeGpsStatus.FRESH, locked.copy(quality = GnssFixQuality.WEAK, satellitesUsedInFix = 4), 5f))
    }

    @Test fun excellentAccuracyBoundaryIsInclusive() {
        assertEquals(ClassicSignalLevel.EXCELLENT, ClassicConnectivityState.gpsRow(HomeGpsStatus.FRESH, locked, 10f).level)
        assertEquals(ClassicSignalLevel.GOOD, ClassicConnectivityState.gpsRow(HomeGpsStatus.FRESH, locked, 10.1f).level)
    }

    @Test fun invalidOrMissingAccuracyDoesNotClaimExcellentOrShowMeters() {
        for (accuracy in listOf(null, -1f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            assertEquals(ClassicConnectionRow("GPS", "Buena | 7 sat", ClassicSignalLevel.GOOD),
                ClassicConnectivityState.gpsRow(HomeGpsStatus.FRESH, locked, accuracy))
        }
    }

    @Test fun zeroAccuracyIsValid() {
        assertEquals(ClassicConnectionRow("GPS", "Excelente | 7 sat | 0 m", ClassicSignalLevel.EXCELLENT),
            ClassicConnectivityState.gpsRow(HomeGpsStatus.FRESH, locked, 0f))
    }

    @Test fun nonPositiveSatelliteCountsAreNotPresentedAsMetrics() {
        for (satellites in listOf(0, -1)) {
            assertEquals(ClassicConnectionRow("GPS", "Excelente | 5 m", ClassicSignalLevel.EXCELLENT),
                ClassicConnectivityState.gpsRow(HomeGpsStatus.FRESH, locked.copy(satellitesUsedInFix = satellites), 5f))
        }
    }

    @Test fun everyNonFreshStateDegradesEverySatelliteQuality() {
        for (status in HomeGpsStatus.entries.filter { it != HomeGpsStatus.FRESH }) {
            for (quality in GnssFixQuality.values()) {
                val row = ClassicConnectivityState.gpsRow(status, locked.copy(quality = quality), 5f)
                assertEquals(ClassicSignalLevel.NONE, row.level)
                assertFalse(row.detail.contains("sat"))
                assertFalse(row.detail.contains(" m"))
            }
        }
    }
}
