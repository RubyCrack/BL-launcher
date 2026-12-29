package com.ruben.launcherruby.features.maps.render

import com.ruben.launcherruby.features.maps.radar.NearbyRadarDisplayPolicy
import com.ruben.launcherruby.features.maps.radar.RadarRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarOverlayPolicyTest {

    @Test
    fun selectedCameraKeepsASlotEvenWithEighteenCloserRearMarkers() {
        val behind = (1L..18L).map { radar(it, 40.0 - it / 100000.0, -3.0, "Rear") }
        val active = radar(30, 40.005, -3.0, "Ahead")
        val visible = NearbyRadarDisplayPolicy.select(behind + active, 40.0, -3.0, active)
        assertEquals(18, visible.size)
        assertTrue(active in visible)
        assertEquals(1, visible.count { it.id == active.id })
    }

    @Test
    fun `identical persistent records produce no overlay work`() {
        val record = radar(10, 40.0, -3.0, "Radar")

        val diff = diff(listOf(record), listOf(record))

        assertTrue(diff.isEmpty)
    }

    @Test
    fun `empty delivery cancels pending batches before resolving empty diff`() {
        val events = mutableListOf<String>()

        val diff = RadarOverlayDeliveryPolicy.resolve(
            cancelPending = { events += "cancel" },
            currentRecords = {
                events += "diff"
                emptyMap<Long, RadarRecord>()
            },
            incoming = emptyList(),
            recordOf = { it }
        )

        assertEquals(listOf("cancel", "diff"), events)
        assertTrue(diff.isEmpty)
    }

    @Test
    fun `empty replacement clears ripple owned by removed radar`() {
        val current = radar(10, 40.0, -3.0, "Radar")

        val diff = diff(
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
                mapOf(record.id to record)
            },
            incoming = listOf(record),
            recordOf = { it }
        )

        assertEquals(listOf("cancel", "diff"), events)
        assertTrue(diff.isEmpty)
    }

    @Test
    fun `persistent title change updates in place without adding or removing marker`() {
        val current = radar(10, 40.0, -3.0, "Radar")
        val incoming = current.copy(title = "Radar · 50 km/h")

        val diff = diff(listOf(current), listOf(incoming))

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

        val diff = diff(listOf(current), listOf(incoming))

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

        val diff = diff(
            current = current,
            incoming = listOf(updated, added)
        )

        assertEquals(listOf(10L), diff.idsToRemove)
        assertEquals(listOf(added), diff.recordsToAdd)
        assertEquals(listOf(updated), diff.recordsToUpdate.map { it.record })
    }

    @Test
    fun `live marker map is read after cancelling pending publications`() {
        data class MarkerEntry(val record: RadarRecord)
        val current = radar(10, 40.0, -3.0, "Radar")
        val changed = current.copy(title = "Changed")
        val markers = mutableMapOf(10L to MarkerEntry(current), 20L to MarkerEntry(current.copy(id = 20)))

        val diff = RadarOverlayDeliveryPolicy.resolve(
            cancelPending = { markers.remove(20L) },
            currentRecords = { markers },
            incoming = listOf(changed),
            recordOf = { it.record }
        )

        assertEquals(emptyList<Long>(), diff.idsToRemove)
        assertEquals(emptyList<RadarRecord>(), diff.recordsToAdd)
        assertEquals(listOf(changed), diff.recordsToUpdate.map { it.record })
    }

    @Test
    fun `nearby map selection returns nearest records within the display cap`() {
        val nearby = (1L..20L).map { id ->
            radar(id, 40.0 + id * 0.00001, -3.0, "Radar $id")
        }
        val far = radar(100, 40.1, -3.0, "Far radar")

        val visible = NearbyRadarDisplayPolicy.select(nearby + far, 40.0, -3.0)

        assertEquals(18, visible.size)
        assertEquals((1L..18L).toList(), visible.map(RadarRecord::id))
        assertFalse(visible.any { it.id == far.id })
        assertEquals(20, nearby.size)
    }

    @Test
    fun `nearby map selection keeps stable nearest eighteen from many tied candidates`() {
        val records = buildList {
            for (meters in 40 downTo 1) {
                val latitudeOffset = meters / 111_320.0
                add(radar(meters.toLong(), latitudeOffset, 0.0, "first-$meters"))
                add(radar((100 - meters).toLong(), -latitudeOffset, 0.0, "higher-id-$meters"))
                add(radar(meters.toLong(), -latitudeOffset, 0.0, "stable-tie-$meters"))
            }
        }

        val visible = NearbyRadarDisplayPolicy.select(records, 0.0, 0.0)

        assertEquals(18, visible.size)
        assertEquals(
            listOf(
                "first-1", "stable-tie-1", "higher-id-1",
                "first-2", "stable-tie-2", "higher-id-2",
                "first-3", "stable-tie-3", "higher-id-3",
                "first-4", "stable-tie-4", "higher-id-4",
                "first-5", "stable-tie-5", "higher-id-5",
                "first-6", "stable-tie-6", "higher-id-6"
            ),
            visible.map(RadarRecord::title)
        )
    }

    @Test
    fun `nearby map selection wraps longitude across the date line`() {
        val acrossDateLine = radar(1, 40.0, -179.99, "Across date line")
        val sameSideButFarther = radar(2, 40.0, 179.94, "Same side")

        val visible = NearbyRadarDisplayPolicy.select(
            listOf(sameSideButFarther, acrossDateLine),
            latitude = 40.0,
            longitude = 179.99
        )

        assertEquals(listOf(acrossDateLine, sameSideButFarther), visible)
    }

    @Test
    fun `nearby map selection rejects invalid origin and record coordinates`() {
        val valid = radar(1, 40.0, -3.0, "Valid")
        val invalidLat = radar(2, 91.0, -3.0, "Invalid lat")
        val invalidLng = radar(3, 40.0, -181.0, "Invalid lng")
        val nanCoord = radar(4, Double.NaN, -3.0, "NaN")

        assertTrue(NearbyRadarDisplayPolicy.select(listOf(valid), Double.NaN, -3.0).isEmpty())
        assertTrue(NearbyRadarDisplayPolicy.select(listOf(valid), 91.0, -3.0).isEmpty())
        assertEquals(
            listOf(valid),
            NearbyRadarDisplayPolicy.select(listOf(invalidLat, invalidLng, nanCoord, valid), 40.0, -3.0)
        )
    }

    private fun diff(current: List<RadarRecord>, incoming: List<RadarRecord>) =
        RadarOverlayDiffPolicy.resolve(current.associateBy(RadarRecord::id), incoming) { it }

    private fun radar(
        id: Long,
        latitude: Double,
        longitude: Double,
        title: String
    ) = RadarRecord(id, latitude, longitude, title)
}
