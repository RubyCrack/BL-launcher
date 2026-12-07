package com.ruben.launcherruby.features.music.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeRadioContinuityGateTest {

    @Test fun abandonedRecoveryCanBeAttemptedAgainWithoutConsumingTheRetry() {
        val gate = armedGate()
        gate.evaluate(true, true, false, 2_000L)
        val abandoned = gate.evaluate(true, false, true, 3_000L)!!
        gate.abandon(abandoned)
        val retried = gate.evaluate(true, false, true, 3_001L)!!
        assertEquals(1, retried.attempt)
        gate.abandon(abandoned)
        assertTrue(gate.isCurrent(retried))
    }

    @Test fun nativeRadioCloseAfterReturningHome_requestsOneRecovery() {
        val gate = armedGate()

        assertNull(gate.evaluate(homeForeground = false, radioActive = true, noMediaActive = false, nowMs = 2_000L))
        assertNull(gate.evaluate(homeForeground = true, radioActive = true, noMediaActive = false, nowMs = 3_000L))
        assertEquals(
            NativeRadioContinuityGate.Recovery("com.jancar.radio", ageMs = 3_000L),
            gate.evaluate(homeForeground = true, radioActive = false, noMediaActive = true, nowMs = 4_000L)
        )
        assertNull(gate.evaluate(homeForeground = true, radioActive = false, noMediaActive = true, nowMs = 4_001L))
    }

    @Test fun sourceCanCloseBeforeHomeReturns() {
        val gate = armedGate()

        gate.evaluate(homeForeground = false, radioActive = true, noMediaActive = false, nowMs = 2_000L)
        assertNull(gate.evaluate(homeForeground = false, radioActive = false, noMediaActive = true, nowMs = 3_000L))
        assertTrue(
            gate.evaluate(homeForeground = true, radioActive = false, noMediaActive = true, nowMs = 4_000L) != null
        )
    }

    @Test fun anotherMediaSourceCancelsRecovery() {
        val gate = armedGate()

        gate.evaluate(homeForeground = false, radioActive = true, noMediaActive = false, nowMs = 2_000L)
        assertNull(gate.evaluate(homeForeground = false, radioActive = false, noMediaActive = false, nowMs = 3_000L))
        assertNull(gate.evaluate(homeForeground = true, radioActive = false, noMediaActive = true, nowMs = 4_000L))
    }

    @Test fun previousMediaSourceDoesNotCancelBeforeRadioBecomesActive() {
        val gate = armedGate()

        assertNull(gate.evaluate(homeForeground = true, radioActive = false, noMediaActive = false, nowMs = 1_500L))
        gate.evaluate(homeForeground = false, radioActive = true, noMediaActive = false, nowMs = 2_000L)

        assertTrue(
            gate.evaluate(homeForeground = true, radioActive = false, noMediaActive = true, nowMs = 3_000L) != null
        )
    }

    @Test fun radioMustHaveActuallyBecomeActive() {
        val gate = armedGate()

        assertNull(gate.evaluate(homeForeground = true, radioActive = false, noMediaActive = true, nowMs = 2_000L))
    }

    @Test fun nonNativePackageDoesNotArm() {
        val gate = NativeRadioContinuityGate(windowMs = 10_000L)

        assertFalse(gate.arm("com.spotify.music", isNativeRadio = false, nowMs = 1_000L))
    }

    @Test fun expiredRequestDoesNotRecover() {
        val gate = armedGate()

        gate.evaluate(homeForeground = false, radioActive = true, noMediaActive = false, nowMs = 2_000L)
        assertNull(gate.evaluate(homeForeground = true, radioActive = false, noMediaActive = true, nowMs = 11_001L))
    }

    @Test fun clearRemovesPendingRecovery() {
        val gate = armedGate()
        gate.evaluate(homeForeground = false, radioActive = true, noMediaActive = false, nowMs = 2_000L)

        gate.clear()

        assertNull(gate.evaluate(homeForeground = true, radioActive = false, noMediaActive = true, nowMs = 3_000L))
    }

    @Test fun aSecondOemClosureCanRecoverButNeverLoopsIndefinitely() {
        val gate = armedGate()
        gate.evaluate(false, true, false, 2_000L)
        val first = requireNotNull(gate.evaluate(true, false, true, 3_000L))
        gate.completed(first, true, 3_100L)
        gate.evaluate(true, true, false, 4_000L)
        val second = requireNotNull(gate.evaluate(true, false, true, 5_000L))
        assertEquals(2, second.attempt)
        gate.completed(second, true, 5_100L)
        gate.evaluate(true, true, false, 6_000L)
        assertNull(gate.evaluate(true, false, true, 7_000L))
    }

    @Test fun failedBinderRecoveryRetriesOnlyAfterCooldownAndAtMostTwice() {
        val gate = armedGate()
        gate.evaluate(false, true, false, 2_000L)
        val first = requireNotNull(gate.evaluate(true, false, true, 3_000L))
        assertNull(gate.evaluate(true, false, true, 3_010L))
        assertEquals(500L, gate.completed(first, false, 3_100L))
        assertNull(gate.evaluate(true, false, true, 3_599L))
        val retry = requireNotNull(gate.evaluate(true, false, true, 3_600L))
        assertEquals(2, retry.attempt)
        assertNull(gate.completed(retry, false, 3_700L))
        assertNull(gate.evaluate(true, false, true, 5_000L))
    }

    @Test fun successfulBinderWithoutSourceRecoveryGetsOneDelayedRecheck() {
        val gate = armedGate()
        gate.evaluate(false, true, false, 2_000L)
        val first = requireNotNull(gate.evaluate(true, false, true, 3_000L))
        assertEquals(1_500L, gate.completed(first, true, 3_100L))
        assertNull(gate.evaluate(true, false, true, 4_599L))
        assertEquals(2, requireNotNull(gate.evaluate(true, false, true, 4_600L)).attempt)
    }

    @Test fun oldBinderResultCannotChangeNewLaunchOrUserSourceSelection() {
        val gate = armedGate()
        gate.evaluate(false, true, false, 2_000L)
        val old = requireNotNull(gate.evaluate(true, false, true, 3_000L))
        gate.arm("com.jancar.radio_v2", true, 3_100L)
        assertNull(gate.completed(old, false, 3_200L))
        assertFalse(gate.isCurrent(old))
        gate.evaluate(false, true, false, 3_300L)
        val current = requireNotNull(gate.evaluate(true, false, true, 3_400L))
        gate.evaluate(true, false, false, 3_500L)
        assertNull(gate.completed(current, false, 3_600L))
        assertNull(gate.evaluate(true, false, true, 5_000L))
    }

    private fun armedGate(): NativeRadioContinuityGate =
        NativeRadioContinuityGate(windowMs = 10_000L).also {
            assertTrue(it.arm("com.jancar.radio", isNativeRadio = true, nowMs = 1_000L))
        }
}
