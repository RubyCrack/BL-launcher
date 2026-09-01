package com.ruben.launcherruby.features.maps

import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MapAttachmentGateTest {
    @Test
    fun liveAttachmentRejectsReplacementUntilIdentityMatchedDetach() {
        val gate = MapAttachmentGate<Any>()
        val firstMap = Any()
        val secondMap = Any()

        assertTrue(gate.attach(firstMap))
        assertFalse(gate.attach(firstMap))
        assertFalse(gate.attach(secondMap))
        assertSame(firstMap, gate.current())
        assertFalse(gate.detach(secondMap))
        assertSame(firstMap, gate.current())
        assertTrue(gate.detach(firstMap))
        assertTrue(gate.attach(secondMap))
        assertSame(secondMap, gate.current())
    }
}
