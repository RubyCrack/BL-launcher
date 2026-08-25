package com.ruben.launcherruby.features.music.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicSessionStartGuardTest {

    @Test
    fun successfulStartReturnsStarted() {
        assertEquals(
            MusicSessionStartResult.Started,
            MusicSessionStartGuard.run { }
        )
    }

    @Test
    fun missingPermissionIsReportedWithoutEscaping() {
        val result = MusicSessionStartGuard.run {
            throw SecurityException("listener disabled")
        }

        assertTrue(result is MusicSessionStartResult.PermissionDenied)
    }

    @Test
    fun oemRuntimeFailureIsReportedWithoutEscaping() {
        val result = MusicSessionStartGuard.run {
            throw IllegalStateException("media service unavailable")
        }

        assertEquals(
            "IllegalStateException",
            (result as MusicSessionStartResult.Unavailable).failureType
        )
    }
}
