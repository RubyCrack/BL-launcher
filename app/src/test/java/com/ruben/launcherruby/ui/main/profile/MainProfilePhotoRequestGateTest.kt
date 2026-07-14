package com.ruben.launcherruby.ui.main.profile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MainProfilePhotoRequestGateTest {
    @Test
    fun replacedFileAtSamePathCreatesDifferentSource() {
        val old = ProfilePhotoSource("/profiles/papa.jpg", 10L, 1_000L, 360)
        val replacement = ProfilePhotoSource("/profiles/papa.jpg", 11L, 1_200L, 360)

        assertNotEquals(old, replacement)
    }

    @Test
    fun newerRequestInvalidatesPreviousTicket() {
        val gate = MainProfilePhotoRequestGate()
        val source = ProfilePhotoSource("/profiles/papa.jpg", 10L, 1_000L, 360)
        val stale = gate.begin(ProfilePhotoSlot.PAPA, source)
        val current = gate.begin(ProfilePhotoSlot.PAPA, source)

        assertFalse(gate.isCurrent(stale, source))
        assertTrue(gate.isCurrent(current, source))
    }

    @Test
    fun cancellationInvalidatesPendingTicket() {
        val gate = MainProfilePhotoRequestGate()
        val source = ProfilePhotoSource("/profiles/ruben.jpg", 10L, 1_000L, 360)
        val ticket = gate.begin(ProfilePhotoSlot.RUBEN, source)

        gate.cancel(ProfilePhotoSlot.RUBEN)

        assertFalse(gate.isCurrent(ticket, source))
    }

    @Test
    fun changedFileInvalidatesDecodedResult() {
        val gate = MainProfilePhotoRequestGate()
        val requested = ProfilePhotoSource("/profiles/papa.jpg", 10L, 1_000L, 360)
        val changed = requested.copy(modifiedMs = 11L)
        val ticket = gate.begin(ProfilePhotoSlot.PAPA, requested)

        assertFalse(gate.isCurrent(ticket, changed))
    }
}
