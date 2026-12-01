package com.ruben.launcherruby.hardware.jancar.connection

import android.os.IBinder
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BinderSessionTest {
    @Test
    fun oldDeathRecipientCannotConsumeReusedBinderSession() {
        val binder = mockk<IBinder>(relaxed = true)
        val recipients = mutableListOf<IBinder.DeathRecipient>()
        val deaths = mutableListOf<BinderSessionIdentity>()
        every { binder.linkToDeath(capture(recipients), 0) } just Runs
        every { binder.unlinkToDeath(any(), 0) } returns true
        val session = BinderSession()

        session.invalidate()
        val old = session.attach(binder) { deaths += it }!!
        session.invalidate()
        val current = session.attach(binder) { deaths += it }!!

        recipients[0].binderDied()
        assertTrue(session.isCurrent(current))
        assertTrue(deaths.isEmpty())

        recipients[1].binderDied()
        assertFalse(session.isCurrent(current))
        assertNull(session.binder)
        assertEquals(current.generation + 1, session.generation)
        assertEquals(listOf(current), deaths)
        assertSame(binder, old.binder)
        verify(exactly = 2) { binder.unlinkToDeath(any(), 0) }
    }

    @Test
    fun linkFailureLeavesNoBinderForThatGeneration() {
        val binder = mockk<IBinder>(relaxed = true)
        every { binder.linkToDeath(any(), 0) } throws IllegalStateException("dead")
        every { binder.unlinkToDeath(any(), 0) } returns false
        val session = BinderSession()
        val generation = session.invalidate()

        assertNull(session.attach(binder) {})
        assertNull(session.binder)
        assertEquals(generation, session.generation)
        verify(exactly = 1) { binder.unlinkToDeath(any(), 0) }
    }
}
