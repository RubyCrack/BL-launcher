package com.ruben.launcherruby.features.music.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicAutoResumeControllerTest {
    private var nowMs = 0L
    private val ready = mutableListOf<String>()
    private val diagnostics = mutableListOf<String>()
    private var playRequests = 0

    @Test
    fun `request play is recorded and obeys the existing retry interval`() {
        val controller = controller()
        controller.mark(SPOTIFY)

        controller.evaluate(session())
        nowMs = 2_999L
        controller.evaluate(session())
        nowMs = 3_000L
        controller.evaluate(session())

        assertEquals(2, playRequests)
    }

    @Test
    fun `playback confirmation is ready exactly once`() {
        val controller = controller()
        controller.mark(SPOTIFY)

        controller.evaluate(session(playing = true))
        controller.evaluate(session(playing = true))

        assertEquals(listOf(SPOTIFY), ready)
    }

    @Test
    fun `manual cancellation prevents late readiness and reports its reason`() {
        val controller = controller(diagnosticToken = 4L)
        controller.mark(SPOTIFY)

        assertTrue(controller.cancel(SPOTIFY, "manual_cancel"))
        controller.evaluate(session(playing = true))

        assertTrue(ready.isEmpty())
        assertTrue(diagnostics.any { it.contains("reason=manual_cancel") })
    }

    @Test
    fun `pending request expires without an active session`() {
        val controller = controller(diagnosticToken = 7L)
        controller.mark(SPOTIFY)
        nowMs = 30_000L

        assertEquals(listOf(SPOTIFY), controller.expire())
        assertFalse(controller.hasPendingRequests())
        assertTrue(diagnostics.single().contains("reason=expired"))
    }

    @Test
    fun `decision diagnostics remain disabled without a diagnostic session`() {
        val controller = controller(diagnosticToken = null)
        controller.mark(SPOTIFY)

        controller.evaluate(session())

        assertTrue(diagnostics.isEmpty())
    }

    private fun controller(diagnosticToken: Long? = null) = MusicAutoResumeController(
        coordinator = MusicAutoResumeCoordinator(
            windowMs = 30_000L,
            retryIntervalMs = 3_000L,
            maxAttempts = 5
        ),
        nowMs = { nowMs },
        diagnosticSessionToken = { diagnosticToken },
        onReady = ready::add,
        onDiagnostic = diagnostics::add,
        diagnosticHeartbeatMs = 60_000L
    )

    private fun session(playing: Boolean = false) = MusicAutoResumeSession(
        packageName = SPOTIFY,
        playingOrBuffering = playing,
        playAllowed = !playing,
        radioActive = false,
        requestPlay = { playRequests++ }
    )

    private companion object {
        const val SPOTIFY = "com.spotify.music"
    }
}
