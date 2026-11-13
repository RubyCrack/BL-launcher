package com.ruben.launcherruby.features.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MusicMetadataDiagnosticsTest {
    @Test fun duplicateEventsAreSuppressedAndTheLimitResetsWithTheSession() {
        val diagnostics = MusicMetadataDiagnostics()
        val state = MusicManager.MusicState(titulo = "Track")

        assertEquals(
            "pkg=-- origin=NONE status=IDLE revision=0 titlePresent=true artistPresent=false nextKnown=false",
            diagnostics.event(1, "", state, 0)
        )
        assertNull(diagnostics.event(1, "--", state, 0))
        diagnostics.clearLastEvent()
        assertNotNull(diagnostics.event(1, "", state, 0))
        repeat(118) { revision ->
            assertNotNull(diagnostics.event(1, "", state, revision.toLong() + 1))
        }
        assertNull(diagnostics.event(1, "", state, 119))
        assertNotNull(diagnostics.event(2, "", state, 119))
    }
}
