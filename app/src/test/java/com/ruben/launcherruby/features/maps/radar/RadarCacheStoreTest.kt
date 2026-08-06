package com.ruben.launcherruby.features.maps.radar

import com.ruben.launcherruby.core.time.ClockSanity
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RadarCacheStoreTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var directory: File
    private lateinit var store: RadarCacheStore

    @Before
    fun setUp() {
        directory = temporaryFolder.newFolder()
        store = RadarCacheStore(directory)
    }

    @Test
    fun findsNearestZoneOnlyWhenAnchorIsWithinTwelveKilometres() {
        assertTrue(store.put(zone(latitude = 0.0, id = 1L)))
        assertTrue(store.put(zone(latitude = 0.05, id = 2L)))

        val nearest = store.findNearest(latitude = 0.04, longitude = 0.0, nowWallMs = NOW_MS)

        assertEquals(2L, requireNotNull(nearest).zone.records.single().id)
        assertTrue(nearest.distanceMeters in 1_100.0..1_120.0)
        assertNull(store.findNearest(latitude = 0.20, longitude = 0.0, nowWallMs = NOW_MS))
    }

    @Test
    fun accessPromotesZoneSoFifthInsertEvictsPreviousLeastRecentlyUsed() {
        assertTrue(store.put(zone(latitude = 0.0, id = 1L)))
        assertTrue(store.put(zone(latitude = 0.2, id = 2L)))
        assertTrue(store.put(zone(latitude = 0.4, id = 3L)))
        assertTrue(store.put(zone(latitude = 0.6, id = 4L)))
        assertEquals(
            1L,
            requireNotNull(store.findNearest(0.0, 0.0, NOW_MS)).zone.records.single().id
        )

        assertTrue(store.put(zone(latitude = 0.8, id = 5L)))

        assertNull(store.findNearest(0.2, 0.0, NOW_MS))
        assertNotNull(store.findNearest(0.0, 0.0, NOW_MS))
        assertNotNull(store.findNearest(0.4, 0.0, NOW_MS))
        assertNotNull(store.findNearest(0.6, 0.0, NOW_MS))
        assertNotNull(store.findNearest(0.8, 0.0, NOW_MS))
    }

    @Test
    fun retryJitterWithinFiveHundredMetresUpsertsTheExistingAnchor() {
        val retryLatitude = latitudeAtDistance(499.9)
        assertTrue(store.put(zone(latitude = 0.0, id = 1L)))
        assertTrue(store.put(zone(latitude = retryLatitude, id = 2L)))

        val hitAtOriginalAnchor = requireNotNull(store.findNearest(0.0, 0.0, NOW_MS))

        assertEquals(2L, hitAtOriginalAnchor.zone.records.single().id)
    }

    @Test
    fun anchorBeyondFiveHundredMetresRemainsDistinctFromRetryJitter() {
        val distinctLatitude = latitudeAtDistance(500.1)
        assertTrue(store.put(zone(latitude = 0.0, id = 1L)))
        assertTrue(store.put(zone(latitude = distinctLatitude, id = 2L)))

        assertEquals(
            1L,
            requireNotNull(store.findNearest(0.0, 0.0, NOW_MS)).zone.records.single().id
        )
        assertEquals(
            2L,
            requireNotNull(store.findNearest(distinctLatitude, 0.0, NOW_MS)).zone.records.single().id
        )
    }

    @Test
    fun successiveRouteAnchorsEightKilometresApartOccupyAllFourMruZones() {
        val anchors = (0..3).map { index -> latitudeAtDistance(index * 8_050.0) }
        anchors.forEachIndexed { index, latitude ->
            assertTrue(store.put(zone(latitude = latitude, id = index + 1L)))
        }

        anchors.forEachIndexed { index, latitude ->
            assertEquals(
                index + 1L,
                requireNotNull(store.findNearest(latitude, 0.0, NOW_MS)).zone.records.single().id
            )
        }
    }

    @Test
    fun staleZoneRemainsEligibleAndReportsKnownAge() {
        val fetchedAtMs = NOW_MS - RadarCacheStore.STALE_AFTER_MS - 1L
        assertTrue(store.put(zone(latitude = 1.0, id = 1L, fetchedAtWallMs = fetchedAtMs)))

        val hit = requireNotNull(store.findNearest(1.0, 0.0, NOW_MS))

        assertEquals(RadarCacheAgeStatus.STALE, hit.age.status)
        assertEquals(RadarCacheStore.STALE_AFTER_MS + 1L, hit.age.ageMs)
    }

    @Test
    fun implausibleOrMissingWallClockAgeIsUnknownButUsable() {
        assertTrue(store.put(zone(latitude = 1.0, id = 1L, fetchedAtWallMs = null)))

        val missingTimestampHit = requireNotNull(store.findNearest(1.0, 0.0, NOW_MS))
        val implausibleNowHit = requireNotNull(
            store.findNearest(
                1.0,
                0.0,
                ClockSanity.MIN_PLAUSIBLE_EPOCH_MS - 1L
            )
        )

        assertEquals(RadarCacheAgeStatus.UNKNOWN, missingTimestampHit.age.status)
        assertNull(missingTimestampHit.age.ageMs)
        assertEquals(RadarCacheAgeStatus.UNKNOWN, implausibleNowHit.age.status)
        assertNull(implausibleNowHit.age.ageMs)
    }

    @Test
    fun emptySuccessfulZoneRoundTripsAsAHit() {
        assertTrue(
            store.put(
                RadarCacheZone(
                    anchorLatitude = 40.4,
                    anchorLongitude = -3.7,
                    fetchedAtWallMs = NOW_MS,
                    records = emptyList()
                )
            )
        )

        val hit = requireNotNull(store.findNearest(40.4, -3.7, NOW_MS))

        assertTrue(hit.zone.records.isEmpty())
        assertEquals(RadarCacheAgeStatus.FRESH, hit.age.status)
    }

    @Test
    fun malformedUnsupportedAndOversizedFilesFailClosed() {
        val primary = File(directory, RadarCacheStore.CACHE_FILE_NAME)
        primary.writeText("""{"version":1,"zones":[""")
        assertNull(store.findNearest(0.0, 0.0, NOW_MS))

        primary.writeText(
            """
            {
              "version":4294967297,
              "zones":[{
                "latitude":0.0,
                "longitude":0.0,
                "fetchedAtWallMs":$NOW_MS,
                "records":[]
              }]
            }
            """.trimIndent()
        )
        assertNull(RadarCacheStore(directory).findNearest(0.0, 0.0, NOW_MS))

        primary.writeBytes(ByteArray(RadarCacheStore.MAX_CACHE_FILE_BYTES + 1) { 'x'.code.toByte() })
        assertNull(RadarCacheStore(directory).findNearest(0.0, 0.0, NOW_MS))
    }

    @Test
    fun putCapsZoneAtTwoThousandRecords() {
        val records = (1L..2_005L).map { id ->
            RadarRecord(id = id, latitude = 40.4, longitude = -3.7, title = "Radar $id")
        }

        assertTrue(
            store.put(
                RadarCacheZone(
                    anchorLatitude = 40.4,
                    anchorLongitude = -3.7,
                    fetchedAtWallMs = NOW_MS,
                    records = records
                )
            )
        )

        val cached = requireNotNull(store.findNearest(40.4, -3.7, NOW_MS)).zone.records
        assertEquals(2_000, cached.size)
        assertEquals(1L, cached.first().id)
        assertEquals(2_000L, cached.last().id)
    }

    @Test
    fun completeTemporaryFileRecoversWhenPrimaryIsMissing() {
        assertTrue(store.put(zone(latitude = 1.0, id = 7L)))
        val primary = File(directory, RadarCacheStore.CACHE_FILE_NAME)
        val temporary = File(directory, RadarCacheStore.TEMPORARY_FILE_NAME)
        assertTrue(primary.renameTo(temporary))

        val hit = RadarCacheStore(directory).findNearest(1.0, 0.0, NOW_MS)

        assertEquals(7L, requireNotNull(hit).zone.records.single().id)
        assertTrue(primary.isFile)
        assertFalse(temporary.exists())
    }

    @Test
    fun validRecoveryFileRestoresMalformedPrimary() {
        assertTrue(store.put(zone(latitude = 1.0, id = 8L)))
        val primary = File(directory, RadarCacheStore.CACHE_FILE_NAME)
        val recovery = File(directory, RadarCacheStore.RECOVERY_FILE_NAME)
        assertTrue(primary.copyTo(recovery).isFile)
        primary.writeText("broken")

        val hit = RadarCacheStore(directory).findNearest(1.0, 0.0, NOW_MS)

        assertEquals(8L, requireNotNull(hit).zone.records.single().id)
        assertTrue(primary.isFile)
        assertFalse(recovery.exists())
    }

    private fun zone(
        latitude: Double,
        id: Long,
        fetchedAtWallMs: Long? = NOW_MS
    ): RadarCacheZone =
        RadarCacheZone(
            anchorLatitude = latitude,
            anchorLongitude = 0.0,
            fetchedAtWallMs = fetchedAtWallMs,
            records = listOf(
                RadarRecord(
                    id = id,
                    latitude = latitude,
                    longitude = 0.0,
                    title = "Radar $id"
                )
            )
        )

    private fun latitudeAtDistance(distanceM: Double): Double =
        Math.toDegrees(distanceM / EARTH_RADIUS_M)

    private companion object {
        const val NOW_MS = 1_800_000_000_000L
        const val EARTH_RADIUS_M = 6_371_000.0
    }
}
