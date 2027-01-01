package com.ruben.launcherruby.features.maps.radar

import com.ruben.launcherruby.core.time.ClockSanity
import com.ruben.launcherruby.features.maps.GeoMath
import java.io.File
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

internal const val RADAR_QUERY_RADIUS_METERS = 10_000
internal const val RADAR_LOOKAHEAD_M = 5_000.0

internal data class RadarCacheZone(
    val anchorLatitude: Double,
    val anchorLongitude: Double,
    val fetchedAtWallMs: Long?,
    val records: List<RadarRecord>
)

internal enum class RadarCacheAgeStatus {
    FRESH,
    STALE,
    UNKNOWN
}

internal data class RadarCacheAge(
    val status: RadarCacheAgeStatus,
    val ageMs: Long?
)

internal data class RadarCacheHit(
    val zone: RadarCacheZone,
    val distanceMeters: Double,
    val age: RadarCacheAge,
    val neighbors: List<RadarCacheZone> = emptyList(),
    val staleNeighbors: Boolean = false
)

/**
 * Blocking file store. Callers must invoke [findNearest] and [put] from an IO dispatcher.
 */
internal class RadarCacheStore(
    private val directory: File
) : RadarZoneStore {
    private val primaryFile = File(directory, CACHE_FILE_NAME)
    private val temporaryFile = File(directory, TEMPORARY_FILE_NAME)
    private val recoveryFile = File(directory, RECOVERY_FILE_NAME)
    private val recoveryStagingFile = File(directory, "$RECOVERY_FILE_NAME.tmp")
    // Accessed only under storageLock on the storage dispatcher, never during Home construction.
    private val recentAnchors by lazy(LazyThreadSafetyMode.NONE) {
        val path = directory.toPath().toAbsolutePath().normalize()
        recentAnchorsByDirectory.getOrPut(path) { ArrayDeque(MAX_ZONES) }
    }

    override fun findNearest(
        latitude: Double,
        longitude: Double,
        nowWallMs: Long
    ): RadarCacheHit? = synchronized(storageLock) {
        if (!GeoMath.isValidCoordinate(latitude, longitude)) return@synchronized null
        val zones = loadRecoverable()

        var nearestIndex = -1
        var nearestDistanceM = Double.POSITIVE_INFINITY
        for (index in zones.indices) {
            val zone = zones[index]
            val distanceM = radarDistanceMeters(
                latitude,
                longitude,
                zone.anchorLatitude,
                zone.anchorLongitude
            )
            if (distanceM < nearestDistanceM) {
                nearestIndex = index
                nearestDistanceM = distanceM
            }
        }
        if (nearestIndex < 0 || nearestDistanceM > ELIGIBILITY_DISTANCE_M) return@synchronized null

        val zone = zones[nearestIndex]
        recordHitInMemory(zone.anchorLatitude, zone.anchorLongitude)
        // Include zones that can contribute before the next probe, without persisting the union.
        val neighbors = zones.filter { other ->
            other !== zone && radarDistanceMeters(
                latitude, longitude, other.anchorLatitude, other.anchorLongitude
            ) <= 2 * RADAR_QUERY_RADIUS_METERS
        }
        RadarCacheHit(
            zone = zone,
            distanceMeters = nearestDistanceM,
            age = resolveAge(zone.fetchedAtWallMs, nowWallMs),
            neighbors = neighbors,
            staleNeighbors = neighbors.any { resolveAge(it.fetchedAtWallMs, nowWallMs).status != RadarCacheAgeStatus.FRESH }
        )
    }

    override fun put(zone: RadarCacheZone): Boolean = synchronized(storageLock) {
        if (!GeoMath.isValidCoordinate(zone.anchorLatitude, zone.anchorLongitude)) return@synchronized false
        val boundedZone = zone.copy(records = zone.records.take(MAX_RECORDS_PER_ZONE))
        if (boundedZone.records.any { !isValidRecord(it) }) return@synchronized false

        val zones = loadRecoverable()
        val retained = orderRetainedByRecency(
            zones.filterNot { existing ->
                radarDistanceMeters(
                    zone.anchorLatitude,
                    zone.anchorLongitude,
                    existing.anchorLatitude,
                    existing.anchorLongitude
                ) <= ANCHOR_IDENTITY_DISTANCE_M
            }
        )
        val candidate = (listOf(boundedZone) + retained).take(MAX_ZONES)
        val bytes = RadarCacheJson.encodeWithinLimit(candidate, MAX_CACHE_FILE_BYTES)
            ?: return@synchronized false
        persist(bytes).also { persisted ->
            if (persisted) recordHitInMemory(boundedZone.anchorLatitude, boundedZone.anchorLongitude)
        }
    }

    private fun recordHitInMemory(latitude: Double, longitude: Double) {
        val key = latitude to longitude
        recentAnchors.remove(key)
        recentAnchors.addFirst(key)
        while (recentAnchors.size > MAX_ZONES) recentAnchors.removeLast()
    }

    private fun orderRetainedByRecency(retained: List<RadarCacheZone>): List<RadarCacheZone> {
        if (recentAnchors.isEmpty() || retained.size <= 1) return retained
        val ordered = ArrayList<RadarCacheZone>(retained.size)
        val remaining = retained.toMutableList()
        for ((anchorLat, anchorLng) in recentAnchors) {
            val iterator = remaining.iterator()
            while (iterator.hasNext()) {
                val zone = iterator.next()
                if (zone.anchorLatitude == anchorLat && zone.anchorLongitude == anchorLng) {
                    ordered += zone
                    iterator.remove()
                }
            }
        }
        ordered.addAll(remaining)
        return ordered
    }

    private fun loadRecoverable(): List<RadarCacheZone> {
        decode(primaryFile)?.let { decoded ->
            deleteQuietly(temporaryFile)
            deleteQuietly(recoveryFile)
            deleteQuietly(recoveryStagingFile)
            return decoded
        }

        decode(temporaryFile)?.let { decoded ->
            if (moveReplace(temporaryFile, primaryFile)) {
                syncDirectory()
                deleteQuietly(recoveryFile)
            }
            deleteQuietly(recoveryStagingFile)
            return decoded
        }

        decode(recoveryFile)?.let { decoded ->
            restoreRecovery(verifyDecode = false)
            deleteQuietly(temporaryFile)
            deleteQuietly(recoveryStagingFile)
            return decoded
        }
        return emptyList()
    }

    private fun persist(bytes: ByteArray): Boolean {
        if (bytes.size > MAX_CACHE_FILE_BYTES) return false
        if (!directory.exists() && !directory.mkdirs()) return false

        return runCatching {
            deleteQuietly(temporaryFile)
            FileOutputStream(temporaryFile).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            val atomicMoved = try {
                Files.move(
                    temporaryFile.toPath(),
                    primaryFile.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
                true
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                false
            }
            if (!atomicMoved) {
                if (!prepareRecovery()) return@runCatching false
                if (!moveReplace(temporaryFile, primaryFile)) {
                    restoreRecovery()
                    return@runCatching false
                }
            }
            syncDirectory()
            deleteQuietly(recoveryFile)
            deleteQuietly(recoveryStagingFile)
            true
        }.getOrDefault(false).also { success ->
            deleteQuietly(temporaryFile)
            if (!success) {
                deleteQuietly(recoveryStagingFile)
                if (!primaryFile.exists()) restoreRecovery()
            }
        }
    }

    private fun prepareRecovery(): Boolean {
        deleteQuietly(recoveryStagingFile)
        if (!primaryFile.isFile) {
            deleteQuietly(recoveryFile)
            return true
        }
        return runCatching {
            Files.copy(
                primaryFile.toPath(),
                recoveryStagingFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
            FileOutputStream(recoveryStagingFile, true).use { it.fd.sync() }
            moveReplace(recoveryStagingFile, recoveryFile)
        }.getOrDefault(false)
    }

    private fun restoreRecovery(verifyDecode: Boolean = true) {
        if (!recoveryFile.isFile) return
        val expectedLength = recoveryFile.length()
        val moved = runCatching {
            Files.copy(
                recoveryFile.toPath(),
                temporaryFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
            FileOutputStream(temporaryFile, true).use { it.fd.sync() }
            moveReplace(temporaryFile, primaryFile)
        }.getOrDefault(false)
        if (moved) syncDirectory()
        val restoredOk = if (verifyDecode) decode(primaryFile) != null
            else moved && primaryFile.isFile && primaryFile.length() == expectedLength
        if (restoredOk) deleteQuietly(recoveryFile)
    }

    private fun syncDirectory() {
        runCatching {
            FileChannel.open(directory.toPath(), StandardOpenOption.READ).use { it.force(true) }
        }
    }

    private fun decode(file: File): List<RadarCacheZone>? {
        val length = file.length()
        if (!file.isFile || length <= 0L || length > MAX_CACHE_FILE_BYTES) return null
        return runCatching {
            // Report malformed UTF-8 so a damaged primary cannot displace a valid backup.
            val text = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8).use { it.readText() }
            RadarCacheJson.decode(text)
        }.getOrNull()
    }

    private fun moveReplace(source: File, destination: File): Boolean = runCatching {
        try {
            Files.move(
                source.toPath(),
                destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                source.toPath(),
                destination.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        }
        true
    }.getOrDefault(false)

    private fun deleteQuietly(file: File) {
        if (file.exists()) runCatching { file.delete() }
    }

    companion object {
        internal fun resolveAge(fetchedAtWallMs: Long?, nowWallMs: Long): RadarCacheAge {
            val ageMs = ClockSanity.plausibleAgeMs(fetchedAtWallMs, nowWallMs)
                ?: return RadarCacheAge(RadarCacheAgeStatus.UNKNOWN, null)
            val status = if (ageMs > STALE_AFTER_MS) RadarCacheAgeStatus.STALE else RadarCacheAgeStatus.FRESH
            return RadarCacheAge(status, ageMs)
        }
        // Home instances share the primary, staging and recovery files.
        private val storageLock = Any()
        // Home recreation shares recency without writing to eMMC on cache hits.
        private val recentAnchorsByDirectory = mutableMapOf<java.nio.file.Path, ArrayDeque<Pair<Double, Double>>>()
        const val CACHE_FILE_NAME = "radar_cache.json"
        const val TEMPORARY_FILE_NAME = "$CACHE_FILE_NAME.tmp"
        const val RECOVERY_FILE_NAME = "$CACHE_FILE_NAME.recovery"
        const val MAX_CACHE_FILE_BYTES = 4 * 1024 * 1024
        const val STALE_AFTER_MS = 30L * 24L * 60L * 60L * 1_000L
        const val ELIGIBILITY_DISTANCE_M = RADAR_QUERY_RADIUS_METERS + RADAR_LOOKAHEAD_M
        // 500 m absorbs retry jitter
        // conservatively while keeping normal 8 km refresh anchors as distinct MRU zones.
        const val ANCHOR_IDENTITY_DISTANCE_M = 500.0
        private const val MAX_ZONES = 4
        private const val MAX_RECORDS_PER_ZONE = 2_000
        private const val MAX_TITLE_CHARS = 256
        private fun isValidRecord(record: RadarRecord): Boolean =
            GeoMath.isValidCoordinate(record.latitude, record.longitude) &&
                record.title.length <= MAX_TITLE_CHARS

    }

    private object RadarCacheJson {
        private const val SCHEMA_VERSION = 1
        private val PREFIX_BYTES = "{\"version\":$SCHEMA_VERSION,\"zones\":[".toByteArray(StandardCharsets.UTF_8)
        private val SUFFIX_BYTES = "]}".toByteArray(StandardCharsets.UTF_8)

        fun encodeWithinLimit(zones: List<RadarCacheZone>, maxBytes: Int): ByteArray? {
            val encodedZones = ArrayList<ByteArray>(zones.size)
            var payloadSize = PREFIX_BYTES.size + SUFFIX_BYTES.size
            for (zone in zones) {
                val encodedZone = encodeZone(zone)
                val nextSize = payloadSize + encodedZone.size + if (encodedZones.isEmpty()) 0 else 1
                if (nextSize > maxBytes) {
                    if (encodedZones.isEmpty()) return null
                    break
                }
                encodedZones += encodedZone
                payloadSize = nextSize
            }
            return encode(encodedZones, payloadSize)
        }

        private fun encode(zones: List<ByteArray>, byteCount: Int): ByteArray = ByteArray(byteCount).also { output ->
            PREFIX_BYTES.copyInto(output)
            var offset = PREFIX_BYTES.size
            zones.forEachIndexed { index, zone ->
                if (index > 0) output[offset++] = ','.code.toByte()
                zone.copyInto(output, destinationOffset = offset)
                offset += zone.size
            }
            SUFFIX_BYTES.copyInto(output, destinationOffset = offset)
        }

        private fun encodeZone(zone: RadarCacheZone): ByteArray = buildString {
            append("{\"latitude\":")
            append(zone.anchorLatitude)
            append(",\"longitude\":")
            append(zone.anchorLongitude)
            append(",\"fetchedAtWallMs\":")
            append(zone.fetchedAtWallMs ?: "null")
            append(",\"records\":[")
            zone.records.forEachIndexed { recordIndex, record ->
                if (recordIndex > 0) append(',')
                append("{\"id\":")
                append(record.id)
                append(",\"latitude\":")
                append(record.latitude)
                append(",\"longitude\":")
                append(record.longitude)
                append(",\"title\":")
                appendQuoted(record.title)
                append('}')
            }
            append("]}")
        }.toByteArray(StandardCharsets.UTF_8)

        fun decode(text: String): List<RadarCacheZone> {
            val reader = JsonCursor(text)
            val zones = reader.readRoot()
            reader.requireEnd()
            return zones
        }

        private fun StringBuilder.appendQuoted(value: String) {
            append('"')
            for (character in value) {
                when (character) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\b' -> append("\\b")
                    '\u000C' -> append("\\f")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> {
                        if (character.code < 0x20) {
                            append("\\u")
                            append(character.code.toString(16).padStart(4, '0'))
                        } else {
                            append(character)
                        }
                    }
                }
            }
            append('"')
        }

        private class JsonCursor(private val input: String) {
            private var index = 0

            fun readRoot(): List<RadarCacheZone> {
                expect('{')
                var version: Long? = null
                var zones: List<RadarCacheZone>? = null
                readMembers { name ->
                    when (name) {
                        "version" -> {
                            check(version == null)
                            version = readLong()
                        }
                        "zones" -> {
                            check(zones == null)
                            zones = readArray(MAX_ZONES, ::readZone)
                        }
                        else -> skipValue()
                    }
                }
                check(version == SCHEMA_VERSION.toLong())
                return requireNotNull(zones)
            }

            fun requireEnd() {
                skipWhitespace()
                check(index == input.length)
            }

            private inline fun <T> readArray(maxSize: Int, readElement: () -> T): List<T> {
                expect('[')
                val result = mutableListOf<T>()
                if (consume(']')) return result
                while (true) {
                    check(result.size < maxSize)
                    result += readElement()
                    if (consume(']')) return result
                    expect(',')
                }
            }

            private fun readZone(): RadarCacheZone {
                expect('{')
                var latitude: Double? = null
                var longitude: Double? = null
                var fetchedAtWallMs: Long? = null
                var hasFetchedAt = false
                var records: List<RadarRecord>? = null
                readMembers { name ->
                    when (name) {
                        "latitude" -> {
                            check(latitude == null)
                            latitude = readDouble()
                        }
                        "longitude" -> {
                            check(longitude == null)
                            longitude = readDouble()
                        }
                        "fetchedAtWallMs" -> {
                            check(!hasFetchedAt)
                            hasFetchedAt = true
                            fetchedAtWallMs = if (consumeLiteral("null")) null else readLong()
                        }
                        "records" -> {
                            check(records == null)
                            records = readArray(MAX_RECORDS_PER_ZONE, ::readRecord)
                        }
                        else -> skipValue()
                    }
                }
                val zone = RadarCacheZone(
                    anchorLatitude = requireNotNull(latitude),
                    anchorLongitude = requireNotNull(longitude),
                    fetchedAtWallMs = fetchedAtWallMs,
                    records = requireNotNull(records)
                )
                check(hasFetchedAt && GeoMath.isValidCoordinate(zone.anchorLatitude, zone.anchorLongitude))
                return zone
            }

            private fun readRecord(): RadarRecord {
                expect('{')
                var id: Long? = null
                var latitude: Double? = null
                var longitude: Double? = null
                var title: String? = null
                readMembers { name ->
                    when (name) {
                        "id" -> {
                            check(id == null)
                            id = readLong()
                        }
                        "latitude" -> {
                            check(latitude == null)
                            latitude = readDouble()
                        }
                        "longitude" -> {
                            check(longitude == null)
                            longitude = readDouble()
                        }
                        "title" -> {
                            check(title == null)
                            title = readString(MAX_TITLE_CHARS)
                        }
                        else -> skipValue()
                    }
                }
                return RadarRecord(
                    id = requireNotNull(id),
                    latitude = requireNotNull(latitude),
                    longitude = requireNotNull(longitude),
                    title = requireNotNull(title)
                ).also { check(isValidRecord(it)) }
            }

            private inline fun readMembers(readValue: (String) -> Unit) {
                if (consume('}')) return
                while (true) {
                    val name = readString()
                    expect(':')
                    readValue(name)
                    if (consume('}')) return
                    expect(',')
                }
            }

            private fun readLong(): Long {
                val token = readNumberToken()
                check('.' !in token && 'e' !in token && 'E' !in token)
                return requireNotNull(token.toLongOrNull())
            }

            private fun readDouble(): Double =
                requireNotNull(readNumberToken().toDoubleOrNull()).also { check(it.isFinite()) }

            private fun readNumberToken(): String {
                skipWhitespace()
                val start = index
                if (peek('-')) index++
                check(index < input.length && input[index].isDigit())
                if (input[index] == '0') {
                    index++
                } else {
                    while (index < input.length && input[index].isDigit()) index++
                }
                if (peek('.')) {
                    index++
                    check(index < input.length && input[index].isDigit())
                    while (index < input.length && input[index].isDigit()) index++
                }
                if (peek('e') || peek('E')) {
                    index++
                    if (peek('+') || peek('-')) index++
                    check(index < input.length && input[index].isDigit())
                    while (index < input.length && input[index].isDigit()) index++
                }
                return input.substring(start, index)
            }

            private fun readString(limit: Int = Int.MAX_VALUE): String {
                skipWhitespace()
                expectRaw('"')
                val start = index
                var decoded: StringBuilder? = null
                while (index < input.length) {
                    val character = input[index++]
                    if (character == '"') return decoded?.toString() ?: input.substring(start, index - 1)
                    check((decoded?.length ?: (index - start - 1)) < limit)
                    when {
                        character == '\\' -> {
                            if (decoded == null) decoded = StringBuilder().append(input, start, index - 1)
                            decoded.append(readEscape())
                        }
                        character.code < 0x20 -> error("Control character")
                        else -> decoded?.append(character)
                    }
                }
                error("Unterminated string")
            }

            private fun skipValue(depth: Int = 0) {
                check(depth <= 16)
                skipWhitespace()
                check(index < input.length)
                when (input[index]) {
                    '{' -> {
                        index++
                        readMembers { skipValue(depth + 1) }
                    }
                    '[' -> {
                        index++
                        if (consume(']')) return
                        while (true) {
                            skipValue(depth + 1)
                            if (consume(']')) return
                            expect(',')
                        }
                    }
                    '"' -> readString()
                    't' -> check(consumeLiteral("true"))
                    'f' -> check(consumeLiteral("false"))
                    'n' -> check(consumeLiteral("null"))
                    else -> readNumberToken()
                }
            }

            private fun readEscape(): Char {
                check(index < input.length)
                return when (val escaped = input[index++]) {
                    '"' -> '"'
                    '\\' -> '\\'
                    '/' -> '/'
                    'b' -> '\b'
                    'f' -> '\u000C'
                    'n' -> '\n'
                    'r' -> '\r'
                    't' -> '\t'
                    'u' -> {
                        check(index + 4 <= input.length)
                        val hex = input.substring(index, index + 4)
                        check(hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' })
                        hex.toInt(16).toChar().also { index += 4 }
                    }
                    else -> error("Invalid escape $escaped")
                }
            }

            private fun consumeLiteral(value: String): Boolean {
                skipWhitespace()
                if (!input.startsWith(value, index)) return false
                index += value.length
                return true
            }

            private fun expect(character: Char) {
                skipWhitespace()
                expectRaw(character)
            }

            private fun expectRaw(character: Char) {
                check(index < input.length && input[index] == character)
                index++
            }

            private fun consume(character: Char): Boolean {
                skipWhitespace()
                if (!peek(character)) return false
                index++
                return true
            }

            private fun peek(character: Char): Boolean =
                index < input.length && input[index] == character

            private fun skipWhitespace() {
                while (index < input.length && input[index].isWhitespace()) index++
            }
        }
    }
}

internal fun radarDistanceMeters(
    firstLatitude: Double,
    firstLongitude: Double,
    secondLatitude: Double,
    secondLongitude: Double
): Double {
    val latitudeDelta = Math.toRadians(secondLatitude - firstLatitude)
    val longitudeDelta = Math.toRadians(secondLongitude - firstLongitude)
    val firstLatitudeRadians = Math.toRadians(firstLatitude)
    val secondLatitudeRadians = Math.toRadians(secondLatitude)
    val latitudeHaversine = sin(latitudeDelta / 2.0)
    val longitudeHaversine = sin(longitudeDelta / 2.0)
    val haversine = latitudeHaversine * latitudeHaversine +
        cos(firstLatitudeRadians) * cos(secondLatitudeRadians) *
        longitudeHaversine * longitudeHaversine
    return 6_371_000.0 * 2.0 * atan2(
        sqrt(haversine),
        sqrt((1.0 - haversine).coerceAtLeast(0.0))
    )
}
