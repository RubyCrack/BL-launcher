package com.ruben.launcherruby.features.weather

import com.ruben.launcherruby.core.time.ClockSanity

/** Time policies for weather reads and retries. The caller supplies both clocks. */
object WeatherPolicy {
    internal fun retryDelayMs(failures: Int, jitterMs: Long): Long =
        ((900_000L shl (failures - 1).coerceIn(0, 2)) + jitterMs.coerceIn(0L, 60_000L))
            .coerceAtMost(3_600_000L)

    /** Un timestamp está caduco si no existe (<=0) o si supera [staleAfterMs] respecto a [now]. */
    fun isStale(now: Long, timestampMs: Long, staleAfterMs: Long, toleranceMs: Long = ClockSanity.DEFAULT_TOLERANCE_MS): Boolean =
        timestampMs <= 0L || isSignificantlyFuture(now, timestampMs, toleranceMs) || now - timestampMs > staleAfterMs

    /** Convert the newest valid persisted activity to the elapsed clock once, on restore.
     * Zero is valid and a negative result denotes activity before this boot.
     */
    internal fun restoreActivityElapsedMs(
        nowWallMs: Long,
        nowElapsedMs: Long,
        lastOkMs: Long,
        lastAttemptMs: Long
    ): Long? = listOf(lastOkMs, lastAttemptMs)
        .filter { it > 0L && !isSignificantlyFuture(nowWallMs, it, ClockSanity.DEFAULT_TOLERANCE_MS) }
        .maxOrNull()
        ?.let { nowElapsedMs - (nowWallMs - it).coerceAtLeast(0L) }

    private fun isSignificantlyFuture(now: Long, timestampMs: Long, toleranceMs: Long): Boolean =
        timestampMs > now && timestampMs - now > toleranceMs
}
