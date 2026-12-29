package com.ruben.launcherruby.features.maps.radar

import com.ruben.launcherruby.features.maps.GeoCoordinate
import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarRelevancePolicyTest {

    private val policy = RadarRelevancePolicy()
    private val origin = GeoCoordinate(0.0, 0.0)

    @Test
    fun `coincident camera at zero metres is detected ahead on southern heading`() {
        val result = policy.select(origin, bearingDegrees = 180f, speedKmh = 90f, records = listOf(radarNorth(1, 0.0)))
        assertEquals(1L, result?.record?.id)
        assertTrue(requireNotNull(result).ahead)
        assertEquals(0f, result.distanceMeters, 0.001f)
    }

    @Test
    fun `candidate at five kilometres is eligible and farther candidate is rejected`() {
        val atLimit = radarNorth(1, 5_000.0)
        val outside = radarNorth(2, 5_000.1)

        assertEquals(1L, policy.select(origin, null, 80f, listOf(atLimit))?.record?.id)
        assertNull(policy.select(origin, null, 80f, listOf(outside)))
    }

    @Test
    fun `directional selection activates at ten kilometres per hour`() {
        val aheadFar = radarNorth(1, 1_000.0)
        val behindNear = radarSouth(2, 100.0)

        val belowThreshold = policy.select(origin, 0f, 9.999f, listOf(aheadFar, behindNear))
        val atThreshold = policy.select(origin, 0f, 10f, listOf(aheadFar, behindNear))

        assertEquals(2L, belowThreshold?.record?.id)
        assertFalse(requireNotNull(belowThreshold).ahead)
        assertEquals(1L, atThreshold?.record?.id)
        assertTrue(requireNotNull(atThreshold).ahead)
    }

    @Test
    fun `urban cone includes fifty degrees on either side`() {
        val north = radarNorth(1, 1_000.0)

        assertTrue(requireNotNull(policy.select(origin, 50f, 50f, listOf(north))).ahead)
        assertTrue(requireNotNull(policy.select(origin, 310f, 50f, listOf(north))).ahead)
        assertNull(policy.select(origin, 50.001f, 50f, listOf(north)))
    }

    @Test
    fun `highway cone starts above fifty and includes thirty five degrees`() {
        val north = radarNorth(1, 1_000.0)

        assertTrue(requireNotNull(policy.select(origin, 35f, 50.001f, listOf(north))).ahead)
        assertNull(policy.select(origin, 35.001f, 50.001f, listOf(north)))
    }

    @Test
    fun `forward candidate always beats a much closer rear candidate`() {
        val aheadFar = radarNorth(1, 4_900.0)
        val behindNear = radarSouth(2, 10.0)

        val result = policy.select(origin, 0f, 30f, listOf(behindNear, aheadFar))

        assertEquals(1L, result?.record?.id)
        assertTrue(requireNotNull(result).ahead)
    }

    @Test
    fun `forward candidates use distance with bounded angular penalty`() {
        val alignedFarther = radarNorth(1, 1_200.0)
        val angledCloser = radarNorthEast(2, 1_000.0)

        val result = policy.select(origin, 0f, 30f, listOf(alignedFarther, angledCloser))

        assertEquals(1L, result?.record?.id)
        assertTrue(requireNotNull(result).ahead)
    }

    @Test
    fun passedCameraIsExcludedButLateralFallbackStillWorks() {
        val behind = radarSouth(1, 15.0)
        val lateral = radarNorth(2, 500.0)
        assertNull(policy.select(origin, 0f, 30f, listOf(behind)))
        assertFalse(requireNotNull(policy.select(origin, 85f, 30f, listOf(lateral))).ahead)
        assertNull(policy.select(origin, 85f, 30f, listOf(radarNorth(3, 500.1))))
    }

    @Test
    fun `without reliable heading nearest candidate is selected as not ahead`() {
        val near = radarSouth(1, 200.0)
        val far = radarNorth(2, 1_000.0)

        val missing = policy.select(origin, null, 80f, listOf(far, near))
        val nonFinite = policy.select(origin, Float.NaN, 80f, listOf(far, near))

        assertEquals(1L, missing?.record?.id)
        assertFalse(requireNotNull(missing).ahead)
        assertEquals(missing, nonFinite)
    }

    @Test
    fun `angle comparison wraps around north`() {
        val north = radarNorth(1, 1_000.0)

        val result = policy.select(origin, 350f, 30f, listOf(north))

        assertEquals(1L, result?.record?.id)
        assertTrue(requireNotNull(result).ahead)
    }

    @Test
    fun `equal scores use stable record id for deterministic selection`() {
        val lowerId = radarNorth(10, 1_000.0)
        val higherId = radarNorth(20, 1_000.0)

        val result = policy.select(origin, 0f, 30f, listOf(higherId, lowerId))

        assertEquals(10L, result?.record?.id)
    }

    @Test
    fun `selection allocates only bounded result objects instead of objects per record`() {
        val records = (0 until 2_000).map { index ->
            radarNorth(id = index.toLong(), distanceM = 4_999.0 - index * 2.0)
        }
        repeat(10) {
            policy.select(origin, bearingDegrees = null, speedKmh = 0f, records = records)
        }

        val allocationBean = ManagementFactory.getThreadMXBean() as ThreadMXBean
        allocationBean.isThreadAllocatedMemoryEnabled = true
        val threadId = Thread.currentThread().id
        val beforeBytes = allocationBean.getThreadAllocatedBytes(threadId)
        var selectedIdChecksum = 0L
        repeat(20) {
            selectedIdChecksum += requireNotNull(
                policy.select(origin, bearingDegrees = null, speedKmh = 0f, records = records)
            ).record.id
        }
        val allocatedBytes = allocationBean.getThreadAllocatedBytes(threadId) - beforeBytes

        assertEquals(39_980L, selectedIdChecksum)
        assertTrue(
            "Radar selection allocated $allocatedBytes bytes for 20 passes",
            allocatedBytes <= 64L * 1_024L
        )
    }

    @Test
    fun `bounding box pre-filter skips far-away radars while preserving in-range and high-latitude selections`() {
        val farRecords = listOf(
            RadarRecord(1L, 1.0, 0.0, "Far north"),
            RadarRecord(2L, 0.0, 1.0, "Far east"),
            RadarRecord(3L, -0.06, 0.0, "Outside lat box"),
            RadarRecord(4L, 0.0, 0.09, "Outside lng box")
        )
        assertNull(policy.select(origin, null, 0f, farRecords))

        val inRange = radarNorth(5L, 4_999.0)
        assertEquals(5L, policy.select(origin, null, 0f, farRecords + inRange)?.record?.id)

        // At 60 deg north, 4,900 m east is ~0.088 deg longitude (> 0.08 deg) and must still be selected.
        val highLatOrigin = GeoCoordinate(60.0, 0.0)
        val highLatEastDelta = Math.toDegrees(4_900.0 / (EARTH_RADIUS_M * kotlin.math.cos(Math.toRadians(60.0))))
        val highLatEastRadar = RadarRecord(6L, 60.0, highLatEastDelta, "Oslo East")
        assertEquals(6L, policy.select(highLatOrigin, null, 0f, listOf(highLatEastRadar))?.record?.id)

        // Antimeridian crossing: ~1.7 km apart across +-180 deg.
        val antimeridianOrigin = GeoCoordinate(40.0, 179.99)
        val acrossDateLine = RadarRecord(7L, 40.0, -179.99, "Date line")
        assertEquals(7L, policy.select(antimeridianOrigin, null, 0f, listOf(acrossDateLine))?.record?.id)
    }

    private fun radarNorth(id: Long, distanceM: Double): RadarRecord =
        radarAtLatitude(id, distanceM)

    private fun radarSouth(id: Long, distanceM: Double): RadarRecord =
        radarAtLatitude(id, -distanceM)

    private fun radarNorthEast(id: Long, distanceM: Double): RadarRecord {
        val componentDegrees = Math.toDegrees(
            distanceM / EARTH_RADIUS_M / Math.sqrt(2.0)
        )
        return RadarRecord(id, componentDegrees, componentDegrees, "Radar")
    }

    private fun radarAtLatitude(id: Long, signedDistanceM: Double): RadarRecord =
        RadarRecord(
            id = id,
            latitude = Math.toDegrees(signedDistanceM / EARTH_RADIUS_M),
            longitude = 0.0,
            title = "Radar"
        )

    private companion object {
        const val EARTH_RADIUS_M = 6_371_000.0
    }
}
