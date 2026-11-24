package com.ruben.launcherruby.features.maps.location

/**
 * Honest GPS fix quality derived from live satellite data (WIN3, gps_findings.md).
 *
 * Replaces the old "had a fix in the last 15 s" heuristic, which stays green even
 * while the dot drifts in an urban canyon. Drives the GPS status icon.
 */
enum class GnssFixQuality { SEARCHING, WEAK, LOCKED }

/**
 * Pure classifier: (satellites used-in-fix, strongest Cn0) → [GnssFixQuality].
 *
 * No Android, no I/O — the only piece of WIN3 that holds real judgement, so it is
 * isolated and fully unit-tested. Thresholds are tunable constants; confirm the
 * Cn0/sat cut-offs against one real on-car GNSS session (see gps_findings.md WIN3).
 */
object GnssFixQualityResolver {

    /** A position fix needs at least this many satellites to be trustworthy at all. */
    const val MIN_SATS_FOR_FIX = 4

    /** Below this satellite count the geometry is too marginal to call a solid lock. */
    const val LOCKED_MIN_SATS = 5

    /** Strongest-satellite Cn0 (dBHz) at/above which the signal is considered strong. */
    const val LOCKED_MIN_CN0 = 30f

    fun resolve(satellitesUsedInFix: Int, maxCn0DbHz: Float): GnssFixQuality = when {
        satellitesUsedInFix < MIN_SATS_FOR_FIX -> GnssFixQuality.SEARCHING
        satellitesUsedInFix >= LOCKED_MIN_SATS &&
            maxCn0DbHz.isFinite() &&
            maxCn0DbHz >= LOCKED_MIN_CN0 -> GnssFixQuality.LOCKED
        else -> GnssFixQuality.WEAK
    }
}
