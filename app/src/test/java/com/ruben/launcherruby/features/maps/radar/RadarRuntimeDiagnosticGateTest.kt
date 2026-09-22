package com.ruben.launcherruby.features.maps.radar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarRuntimeDiagnosticGateTest {
    private val record = RadarRecord(
        id = 7L,
        latitude = 40.4168,
        longitude = -3.7038,
        title = "remote title must stay private",
    )

    @Test
    fun inactiveCanLoggingProducesNoRadarWrites() {
        val events = mutableListOf<String>()
        val gate = RadarRuntimeDiagnosticGate(isActive = { false }, emit = events::add)

        gate.onSnapshot(snapshot())

        assertTrue(events.isEmpty())
    }

    @Test
    fun activeCanLoggingEmitsOnlyDeduplicatedPrivacySafeState() {
        val events = mutableListOf<String>()
        val gate = RadarRuntimeDiagnosticGate(isActive = { true }, emit = events::add)
        val initial = snapshot()

        gate.onSnapshot(initial)
        gate.onSnapshot(
            initial.copy(
                selection = initial.selection?.copy(distanceMeters = 25f),
                updatedAtElapsedMs = 2L,
            )
        )

        assertEquals(
            listOf("RADAR_RUNTIME status=STALE_CACHE source=CACHE records=1 selected=true error=network"),
            events,
        )
        val event = events.single()
        assertFalse(event.contains(record.latitude.toString()))
        assertFalse(event.contains(record.longitude.toString()))
        assertFalse(event.contains(record.title))
        assertFalse(event.contains("bearing="))
        assertFalse(event.contains("distance="))
    }

    @Test
    fun loggingActivatedLaterReceivesTheNextPassiveSnapshot() {
        var active = false
        val events = mutableListOf<String>()
        val gate = RadarRuntimeDiagnosticGate(isActive = { active }, emit = events::add)

        gate.onSnapshot(snapshot())
        active = true
        gate.onSnapshot(snapshot().copy(updatedAtElapsedMs = 3L))

        assertEquals(1, events.size)
        assertTrue(events.single().startsWith("RADAR_RUNTIME status=STALE_CACHE"))
    }

    @Test
    fun aNewCanSessionReceivesTheCurrentStateEvenWhenItsSignatureIsUnchanged() {
        var sessionToken = 1L
        val events = mutableListOf<String>()
        val gate = RadarRuntimeDiagnosticGate(
            isActive = { true },
            sessionToken = { sessionToken },
            emit = events::add,
        )

        gate.onSnapshot(snapshot())
        sessionToken = 2L
        gate.onSnapshot(snapshot().copy(updatedAtElapsedMs = 4L))

        assertEquals(2, events.size)
        assertEquals(events.first(), events.last())
    }

    private fun snapshot() = RadarRuntimeSnapshot(
        status = RadarRuntimeStatus.STALE_CACHE,
        source = RadarRuntimeSource.CACHE,
        records = listOf(record),
        selection = RadarSelection(record, distanceMeters = 120f, ahead = true),
        lastErrorCode = "network_IOException",
        updatedAtElapsedMs = 1L,
    )
}
