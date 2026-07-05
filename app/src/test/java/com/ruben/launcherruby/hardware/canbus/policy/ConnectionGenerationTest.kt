package com.ruben.launcherruby.hardware.canbus.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionGenerationTest {

    @Test
    fun `death from previous binder cannot consume current connection`() {
        val generations = ConnectionGeneration()
        val previous = generations.next()
        val current = generations.next()

        assertFalse(generations.consumeIfCurrent(previous))
        assertTrue(generations.consumeIfCurrent(current))
    }

    @Test
    fun `invalidated binder death is ignored`() {
        val generations = ConnectionGeneration()
        val stale = generations.next()

        generations.invalidate()

        assertFalse(generations.consumeIfCurrent(stale))
    }
}
