package com.ruben.launcherruby.features.music.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeRadioContinuityGateTest {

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

    private fun armedGate(): NativeRadioContinuityGate =
        NativeRadioContinuityGate(windowMs = 10_000L).also {
            assertTrue(it.arm("com.jancar.radio", isNativeRadio = true, nowMs = 1_000L))
        }
}
