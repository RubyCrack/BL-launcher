package com.ruben.launcherruby.features.music.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeRadioAutoReturnGateTest {

    @Test fun nonNativePackageDoesNotArmGate() {
        val gate = NativeRadioAutoReturnGate(windowMs = 30_000L)

        assertFalse(gate.arm("com.spotify.music", isNativeRadio = false, nowMs = 1_000L))
        assertNull(gate.consumeIfReady(radioSourceActive = true, frequencyKnown = true, nowMs = 2_000L))
    }

    @Test fun readinessRequiresRadioSource() {
        val gate = armedGate()

        assertNull(gate.consumeIfReady(radioSourceActive = false, frequencyKnown = true, nowMs = 2_000L))
    }

    @Test fun readinessRequiresKnownFrequency() {
        val gate = armedGate()

        assertNull(gate.consumeIfReady(radioSourceActive = true, frequencyKnown = false, nowMs = 2_000L))
    }

    @Test fun readyNativeRadioReturnsPackageAndRequestAge() {
        val gate = armedGate()

        assertEquals(
            NativeRadioAutoReturnGate.Ready("com.jancar.radio", ageMs = 1_000L),
            gate.consumeIfReady(radioSourceActive = true, frequencyKnown = true, nowMs = 2_000L)
        )
    }

    @Test fun readinessConsumesRequestOnlyOnce() {
        val gate = armedGate()

        assertTrue(gate.consumeIfReady(true, true, nowMs = 2_000L) != null)
        assertNull(gate.consumeIfReady(true, true, nowMs = 2_001L))
    }

    @Test fun requestExpiresAfterWindow() {
        val gate = armedGate()

        assertNull(gate.consumeIfReady(true, true, nowMs = 31_001L))
    }

    @Test fun clearRemovesPendingRequest() {
        val gate = armedGate()

        gate.clear()

        assertNull(gate.consumeIfReady(true, true, nowMs = 2_000L))
    }

    private fun armedGate(): NativeRadioAutoReturnGate =
        NativeRadioAutoReturnGate(windowMs = 30_000L).also {
            assertTrue(it.arm("com.jancar.radio", isNativeRadio = true, nowMs = 1_000L))
        }
}
