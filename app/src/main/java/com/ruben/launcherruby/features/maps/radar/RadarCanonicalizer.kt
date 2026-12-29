package com.ruben.launcherruby.features.maps.radar

import com.ruben.launcherruby.core.time.ClockSanity
import com.ruben.launcherruby.features.maps.GeoMath
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

data class RadarRecord(
    val id: Long,
    val latitude: Double,
    val longitude: Double,
    val title: String
)

internal class RadarCanonicalizer {

    internal data class CoverageResult(
        val records: List<RadarRecord>,
        val hasSurvivingStaleZone: Boolean
    )

    fun coverage(hit: RadarCacheHit, latitude: Double, longitude: Double): List<RadarRecord> =
        coverageWithFreshness(hit, latitude, longitude) { false }.records

    internal fun coverageWithFreshness(
        hit: RadarCacheHit,
        latitude: Double,
        longitude: Double,
        isZoneStale: (RadarCacheZone) -> Boolean
    ): CoverageResult {
        if (hit.neighbors.isEmpty()) {
            val records = canonicalize(hit.zone.records)
            return CoverageResult(records, records.isNotEmpty() && isZoneStale(hit.zone))
        }
        val zones = (listOf(hit.zone) + hit.neighbors).sortedWith(
            compareByDescending<RadarCacheZone> { it.plausibleFetchedAt() != null }
                .thenByDescending { it.plausibleFetchedAt() ?: Long.MIN_VALUE }
        )
        val merged = mutableListOf<RadarRecord>()
        var hasSurvivingStaleZone = false
        for ((index, zone) in zones.withIndex()) {
            val zoneTs = zone.plausibleFetchedAt()
            val zoneStale = isZoneStale(zone)
            for (camera in canonicalize(zone.records)) {
                if (radarDistanceMeters(latitude, longitude, camera.latitude, camera.longitude) > RADAR_QUERY_RADIUS_METERS) continue
                // Only a strictly newer plausible timestamp may supersede an overlapping footprint.
                if (zoneTs != null && (0 until index).any { newer ->
                        val other = zones[newer]
                        val otherTs = other.plausibleFetchedAt()
                        otherTs != null && otherTs > zoneTs &&
                            radarDistanceMeters(other.anchorLatitude, other.anchorLongitude,
                                camera.latitude, camera.longitude) <= RADAR_QUERY_RADIUS_METERS
                    }) continue
                merged.add(camera)
                if (zoneStale) hasSurvivingStaleZone = true
            }
        }
        return CoverageResult(canonicalize(merged), hasSurvivingStaleZone)
    }

    private fun RadarCacheZone.plausibleFetchedAt(): Long? =
        fetchedAtWallMs?.takeUnless(ClockSanity::isImplausible)

    fun canonicalize(records: List<RadarRecord>): List<RadarRecord> {
        val sorted = records.asSequence()
            .filter(::hasValidCoordinates)
            .map { it.copy(title = normalizedTitle(it.title)) }
            .sortedWith(RECORD_ORDER)
            .toList()
        if (sorted.isEmpty()) return emptyList()

        val uniqueIds = collapseDuplicateIds(sorted)
        return collapseNearbyRecords(uniqueIds).take(MAX_RECORDS)
    }

    private fun collapseDuplicateIds(sorted: List<RadarRecord>): List<RadarRecord> {
        val unique = ArrayList<RadarRecord>(sorted.size)
        for (record in sorted) {
            val previousIndex = unique.lastIndex
            val previous = unique.getOrNull(previousIndex)
            if (previous?.id == record.id) {
                unique[previousIndex] = previous.withPreferredTitle(record.title)
            } else {
                unique.add(record)
            }
        }
        return unique
    }

    private fun collapseNearbyRecords(records: List<RadarRecord>): List<RadarRecord> {
        val canonical = ArrayList<RadarRecord>(records.size.coerceAtMost(MAX_RECORDS))
        val canonicalPoints = ArrayList<EarthPoint>(records.size.coerceAtMost(MAX_RECORDS))
        val buckets = HashMap<SpatialCell, MutableList<Int>>()

        for (record in records) {
            val point = EarthPoint.from(record)
            val cell = point.cell()
            val matchIndex = findNearbyRepresentative(
                point,
                cell,
                record.title,
                canonical,
                canonicalPoints,
                buckets
            )
            if (matchIndex == null) {
                if (canonical.size >= MAX_RECORDS) continue
                val index = canonical.size
                canonical.add(record)
                canonicalPoints.add(point)
                buckets.getOrPut(cell) { ArrayList(1) }.add(index)
            } else {
                canonical[matchIndex] = canonical[matchIndex].withPreferredTitle(record.title)
            }
        }
        return canonical
    }

    private fun findNearbyRepresentative(
        point: EarthPoint,
        cell: SpatialCell,
        title: String,
        canonical: List<RadarRecord>,
        canonicalPoints: List<EarthPoint>,
        buckets: Map<SpatialCell, List<Int>>
    ): Int? {
        var bestIndex: Int? = null
        val speedLimit = speedLimitKmh(title)
        for (xOffset in -1..1) {
            for (yOffset in -1..1) {
                for (zOffset in -1..1) {
                    val neighbor = SpatialCell(
                        cell.x + xOffset,
                        cell.y + yOffset,
                        cell.z + zOffset
                    )
                    for (index in buckets[neighbor].orEmpty()) {
                        if (!point.isWithinCollapseDistance(canonicalPoints[index])) continue
                        val existingLimit = speedLimitKmh(canonical[index].title)
                        if (speedLimit != null && existingLimit != null && speedLimit != existingLimit) continue
                        if (bestIndex == null || canonical[index].id < canonical[bestIndex].id) {
                            bestIndex = index
                        }
                    }
                }
            }
        }
        return bestIndex
    }

    private fun RadarRecord.withPreferredTitle(candidateTitle: String): RadarRecord {
        val preferred = preferredTitle(title, candidateTitle)
        return if (preferred == title) this else copy(title = preferred)
    }

    private fun preferredTitle(first: String, second: String): String {
        val firstRank = titleRank(first)
        val secondRank = titleRank(second)
        return when {
            firstRank > secondRank -> first
            secondRank > firstRank -> second
            first <= second -> first
            else -> second
        }
    }

    private fun titleRank(title: String): Int = when {
        title.contains("km/h", ignoreCase = true) && title.any(Char::isDigit) -> 2
        !title.equals(GENERIC_TITLE, ignoreCase = true) -> 1
        else -> 0
    }

    private fun speedLimitKmh(title: String): Double? =
        SPEED_LIMIT_PATTERN.find(title)?.groupValues?.get(1)?.toDoubleOrNull()

    private fun normalizedTitle(title: String): String =
        title.trim().ifEmpty { GENERIC_TITLE }

    private fun hasValidCoordinates(record: RadarRecord): Boolean =
        GeoMath.isValidCoordinate(record.latitude, record.longitude)

    private data class SpatialCell(val x: Int, val y: Int, val z: Int)

    private data class EarthPoint(val x: Double, val y: Double, val z: Double) {
        fun cell(): SpatialCell = SpatialCell(
            floor(x / COLLAPSE_DISTANCE_M).toInt(),
            floor(y / COLLAPSE_DISTANCE_M).toInt(),
            floor(z / COLLAPSE_DISTANCE_M).toInt()
        )

        fun isWithinCollapseDistance(other: EarthPoint): Boolean {
            val dx = x - other.x
            val dy = y - other.y
            val dz = z - other.z
            return dx * dx + dy * dy + dz * dz <= MAX_CHORD_DISTANCE_SQUARED
        }

        companion object {
            fun from(record: RadarRecord): EarthPoint {
                val latitudeRadians = Math.toRadians(record.latitude)
                val longitudeRadians = Math.toRadians(record.longitude)
                val latitudeRadius = EARTH_RADIUS_M * cos(latitudeRadians)
                return EarthPoint(
                    x = latitudeRadius * cos(longitudeRadians),
                    y = latitudeRadius * sin(longitudeRadians),
                    z = EARTH_RADIUS_M * sin(latitudeRadians)
                )
            }
        }
    }

    private companion object {
        const val MAX_RECORDS = 2_000
        const val COLLAPSE_DISTANCE_M = 25.0
        const val EARTH_RADIUS_M = 6_371_000.0
        const val GENERIC_TITLE = "Radar"
        val SPEED_LIMIT_PATTERN = Regex("""(?:^|\s)(\d+(?:\.\d+)?)\s*km/h\b""", RegexOption.IGNORE_CASE)
        val MAX_CHORD_DISTANCE_SQUARED =
            4.0 * EARTH_RADIUS_M * EARTH_RADIUS_M *
                sin(COLLAPSE_DISTANCE_M / (2.0 * EARTH_RADIUS_M)).let { it * it }
        val RECORD_ORDER = compareBy<RadarRecord>(
            RadarRecord::id,
            RadarRecord::latitude,
            RadarRecord::longitude,
            RadarRecord::title
        )
    }
}
