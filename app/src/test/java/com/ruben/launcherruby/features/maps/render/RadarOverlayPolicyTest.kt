package com.ruben.launcherruby.features.maps.render

import com.ruben.launcherruby.features.maps.radar.RadarRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarOverlayPolicyTest {

    @Test
    fun `candidate must be inside threshold and closer than current selection`() {
        assertTrue(isCloserRadar(distance = 0.004, currentMinimum = 0.006, threshold = 0.009))
        assertFalse(isCloserRadar(distance = 0.010, currentMinimum = 0.020, threshold = 0.009))
        assertFalse(isCloserRadar(distance = 0.007, currentMinimum = 0.006, threshold = 0.009))
    }

    @Test
    fun `identical persistent records produce no overlay work`() {
        val record = radar(10, 40.0, -3.0, "Radar")

        val diff = RadarOverlayDiffPolicy.resolve(listOf(record), listOf(record))

        assertTrue(diff.isEmpty)
    }

    @Test
    fun `empty delivery cancels pending batches before resolving empty diff`() {
        val events = mutableListOf<String>()

        val diff = RadarOverlayDeliveryPolicy.resolve(
            cancelPending = { events += "cancel" },
            currentRecords = {
                events += "diff"
                emptyList()
            },
            incoming = emptyList()
        )

        assertEquals(listOf("cancel", "diff"), events)
        assertTrue(diff.isEmpty)
    }

    @Test
    fun `empty replacement clears ripple owned by removed radar`() {
        val current = radar(10, 40.0, -3.0, "Radar")

        val diff = RadarOverlayDiffPolicy.resolve(
            current = listOf(current),
            incoming = emptyList()
        )

        assertEquals(listOf(10L), diff.idsToRemove)
        val cleared = mutableListOf<Long>()
        clearRadarRippleIfRemoved(10L, diff.idsToRemove) { cleared += 10L }
        clearRadarRippleIfRemoved(11L, diff.idsToRemove) { cleared += 11L }
        assertEquals(listOf(10L), cleared)
    }

    @Test
    fun `unchanged delivery cancels pending batches before resolving diff`() {
        val record = radar(10, 40.0, -3.0, "Radar")
        val events = mutableListOf<String>()

        val diff = RadarOverlayDeliveryPolicy.resolve(
            cancelPending = { events += "cancel" },
            currentRecords = {
                events += "diff"
                listOf(record)
            },
            incoming = listOf(record)
        )

        assertEquals(listOf("cancel", "diff"), events)
        assertTrue(diff.isEmpty)
    }

    @Test
    fun `persistent title change updates in place without adding or removing marker`() {
        val current = radar(10, 40.0, -3.0, "Radar")
        val incoming = current.copy(title = "Radar · 50 km/h")

        val diff = RadarOverlayDiffPolicy.resolve(listOf(current), listOf(incoming))

        assertEquals(emptyList<Long>(), diff.idsToRemove)
        assertEquals(emptyList<RadarRecord>(), diff.recordsToAdd)
        assertEquals(
            listOf(
                RadarOverlayRecordUpdate(
                    record = incoming,
                    positionChanged = false,
                    titleChanged = true
                )
            ),
            diff.recordsToUpdate
        )
    }

    @Test
    fun `persistent coordinate change updates in place without adding or removing marker`() {
        val current = radar(10, 40.0, -3.0, "Radar")
        val incoming = current.copy(latitude = 40.000_1, longitude = -3.000_1)

        val diff = RadarOverlayDiffPolicy.resolve(listOf(current), listOf(incoming))

        assertEquals(emptyList<Long>(), diff.idsToRemove)
        assertEquals(emptyList<RadarRecord>(), diff.recordsToAdd)
        assertEquals(
            listOf(
                RadarOverlayRecordUpdate(
                    record = incoming,
                    positionChanged = true,
                    titleChanged = false
                )
            ),
            diff.recordsToUpdate
        )
    }

    @Test
    fun `added removed and updated records remain deterministic`() {
        val current = listOf(
            radar(30, 3.0, 3.0, "Radar"),
            radar(10, 1.0, 1.0, "Radar")
        )
        val updated = radar(30, 3.0, 3.0, "Radar · 80 km/h")
        val added = radar(20, 2.0, 2.0, "Radar")

        val diff = RadarOverlayDiffPolicy.resolve(
            current = current,
            incoming = listOf(updated, added)
        )

        assertEquals(listOf(10L), diff.idsToRemove)
        assertEquals(listOf(added), diff.recordsToAdd)
        assertEquals(listOf(updated), diff.recordsToUpdate.map { it.record })
    }

    private fun radar(
        id: Long,
        latitude: Double,
        longitude: Double,
        title: String
    ) = RadarRecord(id, latitude, longitude, title)
}
