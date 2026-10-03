package com.ruben.launcherruby.core.theme

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperRequestGateTest {
    @Test fun replacementOrDefaultRenderRejectsOlderDecode() {
        val gate = WallpaperRequestGate()
        val target = Any()
        val oldDecode = gate.begin(target)
        val replacement = gate.begin(target)
        assertFalse(gate.isCurrent(target, oldDecode))
        assertTrue(gate.isCurrent(target, replacement))
    }

    @Test fun separateTargetsDoNotInvalidateEachOther() {
        val gate = WallpaperRequestGate()
        val home = Any()
        val settings = Any()
        val homeDecode = gate.begin(home)
        gate.begin(settings)
        assertTrue(gate.isCurrent(home, homeDecode))
    }
}
