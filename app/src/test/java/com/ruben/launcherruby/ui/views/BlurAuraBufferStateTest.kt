package com.ruben.launcherruby.ui.views

import org.junit.Assert.assertEquals
import org.junit.Test

class BlurAuraBufferStateTest {
    @Test
    fun rejectedCandidateIsReusedInsteadOfRotatingIntoThePresentedBuffer() {
        val state = BlurAuraBufferState()

        assertEquals(1, state.nextCandidateIndex())
        state.markPresented(1)

        val rejected = state.nextCandidateIndex()

        assertEquals(0, rejected)
        assertEquals(rejected, state.nextCandidateIndex())

        state.markPresented(rejected)

        assertEquals(1, state.nextCandidateIndex())
    }

    @Test
    fun resetRestoresTheExistingFirstOutputChoice() {
        val state = BlurAuraBufferState()
        state.markPresented(1)
        state.markPresented(0)

        state.reset()

        assertEquals(1, state.nextCandidateIndex())
    }
}
