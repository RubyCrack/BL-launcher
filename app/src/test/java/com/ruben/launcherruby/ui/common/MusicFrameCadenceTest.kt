package com.ruben.launcherruby.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test

class MusicFrameCadenceTest {
    @Test fun independentlyStartedEffectsConvergeOnSharedFrameBoundaries() {
        val foregroundInterval = MusicFrameCadence.FOREGROUND_INTERVAL_MS
        val backgroundInterval = MusicFrameCadence.SLOW_BACKGROUND_INTERVAL_MS
        assertEquals(200L, 167L + MusicFrameCadence.delayMs(foregroundInterval, 167L))
        assertEquals(200L, 131L + MusicFrameCadence.delayMs(backgroundInterval, 131L))
        assertEquals(250L, 200L + MusicFrameCadence.delayMs(foregroundInterval, 200L))
        assertEquals(300L, 200L + MusicFrameCadence.delayMs(backgroundInterval, 200L))
    }

    @Test fun aLateTickDoesNotImmediatelyRedrawAgain() {
        assertEquals(51L, MusicFrameCadence.delayMs(50L, 199L))
    }
}
