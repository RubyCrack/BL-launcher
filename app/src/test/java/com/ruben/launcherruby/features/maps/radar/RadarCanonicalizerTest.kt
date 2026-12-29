package com.ruben.launcherruby.features.maps.radar

import com.ruben.launcherruby.core.time.ClockSanity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RadarCanonicalizerTest {

    private val canonicalizer = RadarCanonicalizer()

    @Test fun newerOverlapWinsEvenWhenTheOlderCenterIsCloser() {
        val base = ClockSanity.MIN_PLAUSIBLE_EPOCH_MS
        val old = radar(1, 0.01, 0.0)
        val current = radar(2, 0.01, 0.0)
        val primary = RadarCacheZone(0.0, 0.0, base + 10_000L, listOf(old))
        val neighbor = RadarCacheZone(0.05, 0.0, base + 20_000L, listOf(current))
        val hit = RadarCacheHit(primary, 0.0, RadarCacheAge(RadarCacheAgeStatus.FRESH, 1L), listOf(neighbor))
        val canonicalizer = RadarCanonicalizer()
        assertEquals(listOf(current), canonicalizer.coverage(hit, 0.0, 0.0))
        val cleared = hit.copy(neighbors = listOf(neighbor.copy(records = emptyList())))
        assertEquals(emptyList<RadarRecord>(), canonicalizer.coverage(cleared, 0.0, 0.0))
    }

    @Test fun implausibleOrNullTimestampsCannotSuppressOverlappingZones() {
        val plausibleTs = ClockSanity.MIN_PLAUSIBLE_EPOCH_MS + 100_000L
        val oldRtc2018 = ClockSanity.MIN_PLAUSIBLE_EPOCH_MS - 1_000L
        val futureRtc = ClockSanity.MAX_PLAUSIBLE_EPOCH_MS + 1_000L
        val camPlausible = radar(1, 0.01, 0.0)
        val cam2018 = radar(2, 0.02, 0.0)
        val camNull = radar(3, 0.03, 0.0)
        val camFuture = radar(4, 0.04, 0.0)
        val primary = RadarCacheZone(0.0, 0.0, oldRtc2018, listOf(cam2018))
        val neighbors = listOf(
            RadarCacheZone(0.0, 0.0, plausibleTs, listOf(camPlausible)),
            RadarCacheZone(0.0, 0.0, null, listOf(camNull)),
            RadarCacheZone(0.0, 0.0, futureRtc, listOf(camFuture))
        )
        val hit = RadarCacheHit(primary, 0.0, RadarCacheAge(RadarCacheAgeStatus.UNKNOWN, null), neighbors)
        assertEquals(listOf(1L, 2L, 3L, 4L), canonicalizer.coverage(hit, 0.0, 0.0).map { it.id })
    }

    @Test fun overlappingZonesRespect2000RecordCapAndCrossZoneProximityDedup() {
        val ts = ClockSanity.MIN_PLAUSIBLE_EPOCH_MS + 10_000L
        val zone1 = RadarCacheZone(0.0, 0.0, ts, (1..1_500).map { radar(it.toLong(), it * 0.000_05, 0.0, "Radar") })
        val zone2 = RadarCacheZone(0.0, 0.0, ts, (1_501..2_500).map { radar(it.toLong(), it * 0.000_05, 0.0, "Radar") } +
            listOf(radar(9_999L, 0.000_05, 0.0, "Radar · 90 km/h")))
        val hit = RadarCacheHit(zone1, 0.0, RadarCacheAge(RadarCacheAgeStatus.FRESH, 1L), listOf(zone2))
        val result = canonicalizer.coverage(hit, 0.0, 0.0)
        assertTrue(result.size <= 2_000)
        assertEquals("Radar · 90 km/h", result.first { it.id == 1L }.title)
    }

    @Test
    fun `invalid coordinates are discarded while inclusive limits remain valid`() {
        val records = listOf(
            radar(1, Double.NaN, 0.0),
            radar(2, 0.0, Double.POSITIVE_INFINITY),
            radar(3, 90.000_001, 0.0),
            radar(4, 0.0, -180.000_001),
            radar(5, 90.0, 180.0),
            radar(6, -90.0, -180.0)
        )

        val result = canonicalizer.canonicalize(records)

        assertEquals(listOf(5L, 6L), result.map { it.id })
    }

    @Test
    fun `duplicate stable ids collapse deterministically even when coordinates differ`() {
        val records = listOf(
            radar(40, 2.0, 2.0),
            radar(40, 1.0, 1.0)
        )

        val result = canonicalizer.canonicalize(records)

        assertEquals(listOf(radar(40, 1.0, 1.0)), result)
    }

    @Test
    fun `records at 25 metres collapse but records beyond the boundary remain`() {
        val exactly25mNorth = Math.toDegrees(25.0 / EARTH_RADIUS_M)
        val beyond25mNorth = Math.toDegrees(25.01 / EARTH_RADIUS_M)

        val atBoundary = canonicalizer.canonicalize(
            listOf(radar(1, 0.0, 0.0), radar(2, exactly25mNorth, 0.0))
        )
        val outsideBoundary = canonicalizer.canonicalize(
            listOf(radar(1, 0.0, 0.0), radar(2, beyond25mNorth, 0.0))
        )

        assertEquals(listOf(1L), atBoundary.map { it.id })
        assertEquals(listOf(1L, 2L), outsideBoundary.map { it.id })
    }

    @Test
    fun `proximity collapse keeps stable id and prefers useful speed title`() {
        val result = canonicalizer.canonicalize(
            listOf(
                radar(10, 0.0, 0.0, "Radar"),
                radar(20, 0.000_01, 0.0, "Radar · 50 km/h")
            )
        )

        assertEquals(
            listOf(radar(10, 0.0, 0.0, "Radar · 50 km/h")),
            result
        )
    }

    @Test
    fun `nearby cameras with different speed limits retain their own positions and titles`() {
        val records = listOf(
            radar(1, 40.0, -3.0, "Radar · 80 km/h"),
            radar(2, 40.000_10, -3.0, "Radar · 50 km/h")
        )

        assertEquals(records, canonicalizer.canonicalize(records))
        assertEquals(records, canonicalizer.canonicalize(records.reversed()))
    }

    @Test
    fun `nearby cameras with equivalent speed limits still collapse`() {
        val first = radar(1, 40.0, -3.0, "Radar · 50 km/h")
        for (title in listOf("Radar · 50 km/h", "Radar · 50.0 KM/H")) {
            val result = canonicalizer.canonicalize(
                listOf(first, radar(2, 40.000_10, -3.0, title))
            )

            assertEquals(1, result.size)
            assertEquals(first.id, result.single().id)
            assertEquals(first.latitude, result.single().latitude, 0.0)
            assertEquals(first.longitude, result.single().longitude, 0.0)
        }
    }

    @Test
    fun `generic nearby record cannot bridge conflicting speed limits`() {
        val records = listOf(
            radar(1, 40.0, -3.0),
            radar(2, 40.000_05, -3.0, "Radar · 80 km/h"),
            radar(3, 40.000_10, -3.0, "Radar · 50 km/h")
        )

        val result = canonicalizer.canonicalize(records)

        assertEquals(
            listOf(records[0].copy(title = records[1].title), records[2]),
            result
        )
    }

    @Test
    fun `output is deterministic regardless of input order`() {
        val records = listOf(
            radar(30, 2.0, 2.0, "Radar"),
            radar(10, 0.0, 0.0, "Radar"),
            radar(20, 0.000_01, 0.0, "Radar · 30 km/h"),
            radar(30, 1.0, 1.0, "Radar · 80 km/h")
        )

        val forward = canonicalizer.canonicalize(records)
        val reversed = canonicalizer.canonicalize(records.reversed())

        assertEquals(forward, reversed)
        assertEquals(
            listOf(
                radar(10, 0.0, 0.0, "Radar · 30 km/h"),
                radar(30, 1.0, 1.0, "Radar · 80 km/h")
            ),
            forward
        )
    }

    @Test
    fun `canonical output is capped at 2000 stable records`() {
        val records = (2_001 downTo 1).map { id ->
            radar(id.toLong(), id * THIRTY_METRES_LATITUDE_DEGREES, 0.0)
        }

        val result = canonicalizer.canonicalize(records)

        assertEquals(2_000, result.size)
        assertEquals(1L, result.first().id)
        assertEquals(2_000L, result.last().id)
    }

    @Test(timeout = 3_000L)
    fun `dense input does not trigger quadratic proximity comparisons`() {
        val records = (10_000 downTo 1).map { id ->
            radar(id.toLong(), 40.416_775, -3.703_790)
        }

        val result = canonicalizer.canonicalize(records)

        assertEquals(1, result.size)
        assertEquals(1L, result.single().id)
        assertTrue(result.single().title.isNotBlank())
    }

    private fun radar(
        id: Long,
        latitude: Double,
        longitude: Double,
        title: String = "Radar"
    ) = RadarRecord(id, latitude, longitude, title)

    private companion object {
        const val EARTH_RADIUS_M = 6_371_000.0
        val THIRTY_METRES_LATITUDE_DEGREES = Math.toDegrees(30.0 / EARTH_RADIUS_M)
    }
}
