package com.ruben.launcherruby.features.maps.location

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure-core tests for the GNSS fix-quality classifier (WIN3, gps_findings.md).
 *
 * The classifier turns the two numbers the GNSS callback exposes
 * (satellites used-in-fix + strongest Cn0) into an honest fix quality.
 * Thresholds are named constants tuned against on-car Cn0/sat counts; these
 * tests pin the decision boundaries so tuning can't silently break behaviour.
 */
class GnssFixQualityResolverTest {

    @Test fun noSatellitesIsSearching() {
        assertEquals(
            GnssFixQuality.SEARCHING,
            GnssFixQualityResolver.resolve(satellitesUsedInFix = 0, maxCn0DbHz = 0f)
        )
    }

    @Test fun belowMinimumSatellitesIsSearchingEvenWithStrongSignal() {
        // 3 sats can't yield a trustworthy 2D/3D fix regardless of how loud they are.
        assertEquals(
            GnssFixQuality.SEARCHING,
            GnssFixQualityResolver.resolve(satellitesUsedInFix = 3, maxCn0DbHz = 45f)
        )
    }

    @Test fun minimumSatellitesWithStrongSignalIsWeakNotLocked() {
        // Exactly the fix floor (4): a position exists but the geometry is marginal → WEAK.
        assertEquals(
            GnssFixQuality.WEAK,
            GnssFixQualityResolver.resolve(satellitesUsedInFix = 4, maxCn0DbHz = 45f)
        )
    }

    @Test fun enoughSatellitesButWeakSignalIsWeak() {
        assertEquals(
            GnssFixQuality.WEAK,
            GnssFixQualityResolver.resolve(satellitesUsedInFix = 8, maxCn0DbHz = 18f)
        )
    }

    @Test fun enoughSatellitesAndStrongSignalIsLocked() {
        assertEquals(
            GnssFixQuality.LOCKED,
            GnssFixQualityResolver.resolve(satellitesUsedInFix = 8, maxCn0DbHz = 38f)
        )
    }

    @Test fun lockBoundaryIsInclusiveOnSatellites() {
        // Exactly LOCKED_MIN_SATS with strong signal → LOCKED.
        assertEquals(
            GnssFixQuality.LOCKED,
            GnssFixQualityResolver.resolve(satellitesUsedInFix = 5, maxCn0DbHz = 35f)
        )
        // One satellite below the lock floor (but above the fix floor) → WEAK.
        assertEquals(
            GnssFixQuality.WEAK,
            GnssFixQualityResolver.resolve(satellitesUsedInFix = 4, maxCn0DbHz = 35f)
        )
    }

    @Test fun lockBoundaryIsInclusiveOnSignal() {
        // Exactly LOCKED_MIN_CN0 → LOCKED.
        assertEquals(
            GnssFixQuality.LOCKED,
            GnssFixQualityResolver.resolve(satellitesUsedInFix = 6, maxCn0DbHz = 30f)
        )
        // Just under the signal floor → WEAK.
        assertEquals(
            GnssFixQuality.WEAK,
            GnssFixQualityResolver.resolve(satellitesUsedInFix = 6, maxCn0DbHz = 29.9f)
        )
    }

    @Test fun negativeInputsAreTreatedAsSearching() {
        // Defensive: a misbehaving HAL must never produce a false LOCKED.
        assertEquals(
            GnssFixQuality.SEARCHING,
            GnssFixQualityResolver.resolve(satellitesUsedInFix = -1, maxCn0DbHz = -1f)
        )
    }

    @Test fun nonFiniteCn0NeverProducesLocked() {
        assertEquals(
            GnssFixQuality.WEAK,
            GnssFixQualityResolver.resolve(satellitesUsedInFix = 8, maxCn0DbHz = Float.POSITIVE_INFINITY)
        )
        assertEquals(
            GnssFixQuality.WEAK,
            GnssFixQualityResolver.resolve(satellitesUsedInFix = 8, maxCn0DbHz = Float.NaN)
        )
    }
}
