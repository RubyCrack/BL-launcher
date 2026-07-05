package com.ruben.launcherruby.features.maps.location

import org.junit.Assert.assertEquals
import org.junit.Test

class GpsIndicatorPolicyTest {

    @Test fun disabledByUserIsDisabled() {
        assertEquals(
            GpsIndicatorState.DISABLED,
            resolve(enabledByUser = false, providerEnabled = true)
        )
    }

    @Test fun disabledProviderIsDisabled() {
        assertEquals(
            GpsIndicatorState.DISABLED,
            resolve(enabledByUser = true, providerEnabled = false)
        )
    }

    @Test fun missingFixIsWaiting() {
        assertEquals(
            GpsIndicatorState.WAITING,
            resolve(lastFixAtMs = 0L, nowMs = 1_000L)
        )
    }

    @Test fun fixAtFreshnessBoundaryIsStillFresh() {
        assertEquals(
            GpsIndicatorState.LOCKED,
            resolve(lastFixAtMs = 1_000L, nowMs = 16_000L)
        )
    }

    @Test fun fixOneMillisecondPastBoundaryIsWaitingEvenIfQualityWasLocked() {
        assertEquals(
            GpsIndicatorState.WAITING,
            resolve(lastFixAtMs = 1_000L, nowMs = 16_001L)
        )
    }

    @Test fun freshWeakFixIsWeak() {
        assertEquals(
            GpsIndicatorState.WEAK,
            resolve(quality = GnssFixQuality.WEAK)
        )
    }

    @Test fun freshSearchingFixIsWaiting() {
        assertEquals(
            GpsIndicatorState.WAITING,
            resolve(quality = GnssFixQuality.SEARCHING)
        )
    }

    @Test fun freshFixWithoutGnssSampleUsesLockedFallback() {
        assertEquals(
            GpsIndicatorState.LOCKED,
            resolve(quality = null)
        )
    }

    private fun resolve(
        enabledByUser: Boolean = true,
        providerEnabled: Boolean = true,
        lastFixAtMs: Long = 1_000L,
        nowMs: Long = 2_000L,
        quality: GnssFixQuality? = GnssFixQuality.LOCKED
    ): GpsIndicatorState = GpsIndicatorPolicy.resolve(
        enabledByUser = enabledByUser,
        providerEnabled = providerEnabled,
        lastFixAtMs = lastFixAtMs,
        nowMs = nowMs,
        recentWindowMs = 15_000L,
        quality = quality
    )
}
