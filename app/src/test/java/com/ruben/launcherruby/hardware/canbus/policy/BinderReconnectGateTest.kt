package com.ruben.launcherruby.hardware.canbus.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BinderReconnectGateTest {

    @Test
    fun `only one reconnect can be pending`() {
        val gate = BinderReconnectGate()

        val request = gate.request()
        assertNotNull(request)
        assertNull(gate.request())
        assertTrue(gate.consume(request!!))
        assertFalse(gate.consume(request))
        assertNotNull(gate.request())
    }

    @Test
    fun `cancel discards a pending reconnect`() {
        val gate = BinderReconnectGate()

        val cancelled = gate.request()
        assertNotNull(cancelled)
        gate.cancel()
        val replacement = gate.request()

        assertNotNull(replacement)
        assertFalse(gate.consume(cancelled!!))
        assertTrue(gate.consume(replacement!!))
    }
}
