package com.ruben.launcherruby.features.weather

import com.ruben.launcherruby.core.time.ClockSanity

/** Time policies for weather reads and retries. The caller supplies both clocks. */
object WeatherPolicy {
    internal fun retryDelayMs(failures: Int, jitterMs: Long): Long =
        ((900_000L shl (failures - 1).coerceIn(0, 2)) + jitterMs.coerceIn(0L, 60_000L))
            .coerceAtMost(3_600_000L)

    /** Un timestamp está caduco si no es plausible o si supera [staleAfterMs] respecto a [now]. */
    fun isStale(now: Long, timestampMs: Long, staleAfterMs: Long, toleranceMs: Long = ClockSanity.DEFAULT_TOLERANCE_MS): Boolean {
        val ageMs = ClockSanity.plausibleAgeMs(timestampMs, now, toleranceMs) ?: return true
        return ageMs > staleAfterMs
    }

    /** Convert the newest valid persisted activity to the elapsed clock once, on restore.
     * Zero is valid and a negative result denotes activity before this boot.
     */
    internal fun restoreActivityElapsedMs(
        nowWallMs: Long,
        nowElapsedMs: Long,
        lastOkMs: Long,
        lastAttemptMs: Long
    ): Long? {
        val ages = listOf(lastOkMs, lastAttemptMs).mapNotNull {
            ClockSanity.plausibleAgeMs(it, nowWallMs, ClockSanity.DEFAULT_TOLERANCE_MS)
        }
        return ages.minOrNull()?.let { nowElapsedMs - it }
    }
}
