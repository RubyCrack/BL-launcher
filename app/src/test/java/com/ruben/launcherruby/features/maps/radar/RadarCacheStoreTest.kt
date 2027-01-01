package com.ruben.launcherruby.features.maps.radar

import com.ruben.launcherruby.core.time.ClockSanity
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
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
    fun interleavedStoresKeepZonesWrittenByAnotherInstance() {
        assertTrue(store.put(zone(latitude = 0.0, id = 1L)))
        val other = RadarCacheStore(directory)
        assertNotNull(other.findNearest(0.0, 0.0, NOW_MS))
        assertTrue(store.put(zone(latitude = 0.2, id = 2L)))
        assertTrue(other.put(zone(latitude = 0.4, id = 3L)))

        val reader = RadarCacheStore(directory)
        for ((latitude, id) in listOf(0.0 to 1L, 0.2 to 2L, 0.4 to 3L)) {
            assertEquals(id, requireNotNull(reader.findNearest(latitude, 0.0, NOW_MS)).zone.records.single().id)
        }
    }

    @Test
    fun mruPromotionCannotOverwriteZonesWrittenByAnotherInstance() {
        assertTrue(store.put(zone(latitude = 0.0, id = 1L)))
        assertTrue(store.put(zone(latitude = 0.2, id = 2L)))
        val other = RadarCacheStore(directory)
        assertNotNull(other.findNearest(0.2, 0.0, NOW_MS))
        assertTrue(store.put(zone(latitude = 0.4, id = 3L)))
        assertNotNull(other.findNearest(0.0, 0.0, NOW_MS))

        val reader = RadarCacheStore(directory)
        assertEquals(3L, requireNotNull(reader.findNearest(0.4, 0.0, NOW_MS)).zone.records.single().id)
    }

    @Test
    fun hitFromAnotherStoreKeepsZoneDuringNextEvictionWithoutWritingOnRead() {
        repeat(4) { index -> assertTrue(store.put(zone(latitude = index * 0.2, id = index + 1L))) }
        val primary = File(directory, RadarCacheStore.CACHE_FILE_NAME)
        val before = primary.readText()
        val other = RadarCacheStore(File(directory, "."))
        assertNotNull(other.findNearest(0.0, 0.0, NOW_MS))
        assertEquals(before, primary.readText())

        assertTrue(store.put(zone(latitude = 0.8, id = 5L)))
        assertNotNull(other.findNearest(0.0, 0.0, NOW_MS))
        assertNull(other.findNearest(0.2, 0.0, NOW_MS))
    }

    @Test
    fun parallelStoresSerializeStagingAndKeepAllFourZones() {
        val executor = Executors.newFixedThreadPool(4)
        try {
            repeat(3) { round ->
                val folder = temporaryFolder.newFolder("parallel-$round")
                val writers = (0..3).map { index ->
                    RadarCacheStore(if (index % 2 == 0) folder else File(folder, ".")).also {
                        assertNull(it.findNearest(0.0, 0.0, NOW_MS))
                    }
                }
                val ready = CountDownLatch(4)
                val start = CountDownLatch(1)
                val futures = writers.mapIndexed { index, writer ->
                    executor.submit<Boolean> {
                        ready.countDown()
                        check(start.await(5, TimeUnit.SECONDS))
                        writer.put(zone(latitude = index * 0.2, id = index + 1L))
                    }
                }
                try { assertTrue(ready.await(5, TimeUnit.SECONDS)) } finally { start.countDown() }
                futures.forEach { assertTrue(it.get(5, TimeUnit.SECONDS)) }
                val reader = RadarCacheStore(folder)
                for (index in 0..3) {
                    assertEquals(index + 1L,
                        requireNotNull(reader.findNearest(index * 0.2, 0.0, NOW_MS)).zone.records.single().id)
                }
                assertFalse(File(folder, RadarCacheStore.TEMPORARY_FILE_NAME).exists())
                assertFalse(File(folder, RadarCacheStore.RECOVERY_FILE_NAME).exists())
            }
        } finally {
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        }
    }

    @Test
    fun findsNearestZoneWhileItsCoverageIntersectsTheLookahead() {
        assertTrue(store.put(zone(latitude = 0.0, id = 1L)))
        assertTrue(store.put(zone(latitude = 0.05, id = 2L)))

        val nearest = store.findNearest(latitude = 0.04, longitude = 0.0, nowWallMs = NOW_MS)

        assertEquals(2L, requireNotNull(nearest).zone.records.single().id)
        assertTrue(nearest.distanceMeters in 1_100.0..1_120.0)
        assertNotNull(store.findNearest(latitude = 0.18, longitude = 0.0, nowWallMs = NOW_MS))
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
    fun unknownFieldsInSchemaV1AreSkippedWhileInvalidUnicodeEscapesFailClosed() {
        val primary = File(directory, RadarCacheStore.CACHE_FILE_NAME)
        val record = """{"id":1,"latitude":40.4,"longitude":-3.7,"title":"Radar","extra":{"nested":[1,true,null,"x"]}}"""
        val zone = """{"latitude":40.4,"longitude":-3.7,"fetchedAtWallMs":$NOW_MS,"records":[$record],"futureFlag":true}"""
        primary.writeText("""{"version":1,"zones":[$zone],"futureMeta":"ok"}""")
        val hit = requireNotNull(store.findNearest(40.4, -3.7, NOW_MS))
        assertEquals(1, hit.zone.records.size)
        assertEquals("Radar", hit.zone.records.single().title)

        primary.writeText("""{"version":1,"zones":[{"latitude":40.4,"longitude":-3.7,"fetchedAtWallMs":$NOW_MS,"records":[{"id":1,"latitude":40.4,"longitude":-3.7,"title":"\u-001"}]}]}""")
        assertEquals(null, store.findNearest(40.4, -3.7, NOW_MS))
    }

    @Test
    fun malformedUnsupportedAndOversizedFilesFailClosed() {
        val primary = File(directory, RadarCacheStore.CACHE_FILE_NAME)
        val zone = """{"latitude":0.0,"longitude":0.0,"fetchedAtWallMs":$NOW_MS,"records":[]}"""
        val record = """{"id":1,"latitude":0.0,"longitude":0.0,"title":"Radar"}"""
        val valid = """{"version":1,"zones":[$zone]}"""
        val invalid = listOf(
            """{"version":1,"zones":[""",
            valid.replace("\"version\":1", "\"version\":4294967297"),
            valid.replace(zone, List(5) { zone }.joinToString(",")),
            valid.replace("[]", "[${List(2_001) { record }.joinToString(",")}]"),
            valid.replace("[]", "[$record,]"),
            valid.replace("[]", "[$record]").replace("Radar", "a".repeat(257)),
            valid.replace("[]", "[$record]").replace("Radar", "\\n".repeat(257)),
            valid.replace("[]", "[$record"),
            valid.dropLast(2) + ",]}",
            valid.dropLast(1)
        )
        invalid.forEach { json ->
            primary.writeText(json)
            assertNull(json.take(200), RadarCacheStore(directory).findNearest(0.0, 0.0, NOW_MS))
        }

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
    fun invalidUtf8InTitleRestoresValidBackupInsteadOfPublishingReplacementText() {
        assertTrue(store.put(zone(latitude = 1.0, id = 8L)))
        val primary = File(directory, RadarCacheStore.CACHE_FILE_NAME)
        val recovery = File(directory, RadarCacheStore.RECOVERY_FILE_NAME)
        primary.copyTo(recovery)
        val bytes = primary.readBytes()
        bytes[bytes.indexOf('R'.code.toByte())] = 0xff.toByte()
        primary.writeBytes(bytes)

        assertEquals("Radar 8", store.findNearest(1.0, 0.0, NOW_MS)?.zone?.records?.single()?.title)
        assertFalse(recovery.exists())
        assertEquals("Radar 8", RadarCacheStore(directory).findNearest(1.0, 0.0, NOW_MS)?.zone?.records?.single()?.title)
    }

    @Test
    fun escapedAndPlainTitlesRoundTripAtDecodedLengthLimit() {
        val base = zone(1.0, 8L)
        val titles = listOf("", "Señal 🚗", "A".repeat(256), "Á\"\\\n\u0001🚗".padEnd(256, 'x'))
        val records = titles.mapIndexed { i, title -> base.records.single().copy(id = i.toLong(), title = title) }
        assertTrue(store.put(base.copy(records = records)))
        assertEquals(records, store.findNearest(1.0, 0.0, NOW_MS)?.zone?.records)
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

    @Test
    fun findNearestDoesNotRewritePrimaryFileOnCacheHit() {
        assertTrue(store.put(zone(latitude = 0.0, id = 1L)))
        assertTrue(store.put(zone(latitude = 0.2, id = 2L)))
        val primary = File(directory, RadarCacheStore.CACHE_FILE_NAME)
        assertTrue(primary.setLastModified(1_000L))

        val hit = requireNotNull(store.findNearest(0.0, 0.0, NOW_MS))

        assertEquals(1L, hit.zone.records.single().id)
        assertEquals(1_000L, primary.lastModified())
    }

    @Test
    fun putEvictsOldestZonesWhenCombinedPayloadExceedsFourMegabytes() {
        val denseTitle = "漢".repeat(256)
        fun denseZone(latitude: Double, idOffset: Long): RadarCacheZone =
            RadarCacheZone(
                anchorLatitude = latitude,
                anchorLongitude = 0.0,
                fetchedAtWallMs = NOW_MS,
                records = (1L..2_000L).map { idx ->
                    RadarRecord(
                        id = idOffset + idx,
                        latitude = latitude,
                        longitude = 0.0,
                        title = denseTitle
                    )
                }
            )

        assertTrue(store.put(denseZone(latitude = 0.0, idOffset = 0L)))
        assertTrue(store.put(denseZone(latitude = 0.2, idOffset = 10_000L)))
        assertNotNull(store.findNearest(0.0, 0.0, NOW_MS))
        assertNotNull(store.findNearest(0.2, 0.0, NOW_MS))

        assertTrue(store.put(denseZone(latitude = 0.4, idOffset = 20_000L)))

        assertNull(store.findNearest(0.0, 0.0, NOW_MS))
        assertNotNull(store.findNearest(0.2, 0.0, NOW_MS))
        assertNotNull(store.findNearest(0.4, 0.0, NOW_MS))
        assertTrue(File(directory, RadarCacheStore.CACHE_FILE_NAME).length() <= RadarCacheStore.MAX_CACHE_FILE_BYTES)
        assertEquals(
            denseTitle,
            requireNotNull(store.findNearest(0.4, 0.0, NOW_MS)).zone.records.first().title
        )
    }

    @Test
    fun putKeepsExactUtf8ByteLimitAndEvictsOldestWhenPayloadExceedsByOneByte() {
        fun denseZone(latitude: Double, firstId: Long, count: Int, title: String) =
            RadarCacheZone(
                anchorLatitude = latitude,
                anchorLongitude = 0.0,
                fetchedAtWallMs = NOW_MS,
                records = (1..count).map { index ->
                    RadarRecord(
                        id = firstId + index,
                        latitude = latitude,
                        longitude = 0.0,
                        title = title
                    )
                }
            )

        assertTrue(store.put(denseZone(0.0, 0L, 2_000, "\u0001".repeat(256))))
        assertTrue(store.put(denseZone(0.2, 3_000L, 2_000, "é".repeat(100))))
        assertTrue(store.put(denseZone(0.4, 6_000L, 1, "Older")))
        val target = denseZone(0.6, 9_000L, 2_000, "")
        assertTrue(store.put(target))

        val primary = File(directory, RadarCacheStore.CACHE_FILE_NAME)
        val remainingBytes = RadarCacheStore.MAX_CACHE_FILE_BYTES - primary.length().toInt()
        assertTrue(remainingBytes in 1..(2_000 * 256))
        var charactersLeft = remainingBytes
        val exactRecords = target.records.map { record ->
            val titleLength = minOf(charactersLeft, 256)
            charactersLeft -= titleLength
            record.copy(title = "x".repeat(titleLength))
        }
        assertEquals(0, charactersLeft)
        val exactTarget = target.copy(records = exactRecords)

        assertTrue(store.put(exactTarget))
        assertEquals(RadarCacheStore.MAX_CACHE_FILE_BYTES.toLong(), primary.length())

        val expandableIndex = exactRecords.indexOfFirst { it.title.length < 256 }
        assertTrue(expandableIndex >= 0)
        val oneByteLargerRecords = exactRecords.toMutableList().apply {
            this[expandableIndex] = this[expandableIndex].copy(
                title = this[expandableIndex].title + "x"
            )
        }

        assertTrue(store.put(exactTarget.copy(records = oneByteLargerRecords)))
        assertTrue(primary.length() < RadarCacheStore.MAX_CACHE_FILE_BYTES)
        assertNull(store.findNearest(0.0, 0.0, NOW_MS))
        assertNotNull(store.findNearest(0.2, 0.0, NOW_MS))
        assertNotNull(store.findNearest(0.4, 0.0, NOW_MS))
        assertEquals(
            oneByteLargerRecords,
            requireNotNull(store.findNearest(0.6, 0.0, NOW_MS)).zone.records
        )
    }

    @Test
    fun missingPrimaryWithValidRecoveryRestoresPrimaryAndDeletesRecovery() {
        assertTrue(store.put(zone(latitude = 1.0, id = 9L)))
        val primary = File(directory, RadarCacheStore.CACHE_FILE_NAME)
        val recovery = File(directory, RadarCacheStore.RECOVERY_FILE_NAME)
        val temporary = File(directory, RadarCacheStore.TEMPORARY_FILE_NAME)
        assertTrue(primary.copyTo(recovery).isFile)
        assertTrue(primary.delete())

        val hit = RadarCacheStore(directory).findNearest(1.0, 0.0, NOW_MS)

        assertEquals(9L, requireNotNull(hit).zone.records.single().id)
        assertTrue(primary.isFile)
        assertFalse(recovery.exists())
        assertFalse(temporary.exists())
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
