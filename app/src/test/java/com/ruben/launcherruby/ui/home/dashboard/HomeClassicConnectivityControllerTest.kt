package com.ruben.launcherruby.ui.home.dashboard

import com.ruben.launcherruby.features.maps.location.GnssFixQuality
import com.ruben.launcherruby.features.maps.location.GnssSignalSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeClassicConnectivityControllerTest {

    @Test
    fun startStopGenerationRejectsStaleCompletion() {
        val requests = mutableListOf<ClassicConnectivitySampleRequest>()
        val gate = ClassicConnectivitySamplingGate(requests::add)

        assertTrue(gate.start())
        val firstRequest = requests.single()
        assertTrue(gate.accepts(firstRequest))
        assertFalse(gate.start())
        assertEquals(1, requests.size)

        assertTrue(gate.stop())
        assertFalse(gate.accepts(firstRequest))
        gate.onCadence()
        gate.requestFullSampleNow()
        assertEquals(1, requests.size)
        assertFalse(gate.stop())

        assertTrue(gate.start())
        val secondRequest = requests.last()
        assertTrue(firstRequest.generation != secondRequest.generation)
        assertFalse(gate.accepts(firstRequest))
        assertTrue(gate.accepts(secondRequest))
    }

    @Test
    fun fullSamplingCadenceIsThreeSeconds() {
        assertEquals(3_000L, CLASSIC_CONNECTIVITY_REFRESH_INTERVAL_MS)
    }

    @Test
    fun gnssUpdateWaitsForCadenceWithoutRequestingFullSample() {
        val requests = mutableListOf<ClassicConnectivitySampleRequest>()
        val gate = ClassicConnectivitySamplingGate(requests::add)
        val snapshot = GnssSignalSnapshot(
            quality = GnssFixQuality.LOCKED,
            satellitesUsedInFix = 7,
            maxCn0DbHz = 31f
        )

        gate.start()
        assertTrue(gate.onGnssSignal(snapshot))
        assertEquals(1, requests.size)
        assertFalse(gate.onGnssSignal(snapshot))
        assertEquals(1, requests.size)

        gate.onCadence()
        assertEquals(2, requests.size)
        assertEquals(snapshot, requests.last().gnssSignal)
    }

    @Test
    fun permissionAndOemFailuresRenderNeutralRows() {
        val permissionFailure = ClassicConnectivityRowPolicy.sampleOrNeutral("Wi-Fi") {
            throw SecurityException("denied")
        }
        val oemFailure = ClassicConnectivityRowPolicy.sampleOrNeutral("Bluetooth") {
            throw IllegalStateException("missing service")
        }

        assertEquals(
            ClassicConnectionRow("Wi-Fi", "No disponible", ClassicSignalLevel.NONE),
            permissionFailure
        )
        assertEquals(
            ClassicConnectionRow("Bluetooth", "No disponible", ClassicSignalLevel.NONE),
            oemFailure
        )
    }

    @Test
    fun rowChangesSelectOnlyRowsThatNeedRendering() {
        val state = ClassicConnectivityState(
            bluetooth = ClassicConnectionRow("Bluetooth", "Disponible", ClassicSignalLevel.NONE),
            wifi = ClassicConnectionRow("Wi-Fi", "Casa | Buena", ClassicSignalLevel.GOOD),
            gps = ClassicConnectionRow("GPS", "Buena | 7 sat", ClassicSignalLevel.GOOD)
        )

        assertEquals(
            ClassicConnectivityRowChanges(bluetooth = true, wifi = true, gps = true),
            ClassicConnectivityRenderPolicy.changedRows(previous = null, current = state)
        )
        assertEquals(
            ClassicConnectivityRowChanges(bluetooth = false, wifi = false, gps = false),
            ClassicConnectivityRenderPolicy.changedRows(previous = state, current = state)
        )

        val wifiChanged = state.copy(
            wifi = state.wifi.copy(detail = "Garage | Excelente", level = ClassicSignalLevel.EXCELLENT)
        )
        assertEquals(
            ClassicConnectivityRowChanges(bluetooth = false, wifi = true, gps = false),
            ClassicConnectivityRenderPolicy.changedRows(previous = state, current = wifiChanged)
        )
    }
}
