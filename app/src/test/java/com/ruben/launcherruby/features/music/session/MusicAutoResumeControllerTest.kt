package com.ruben.launcherruby.features.music.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicAutoResumeControllerTest {
    private var nowMs = 0L
    private val ready = mutableListOf<String>()
    private val diagnostics = mutableListOf<String>()
    private val playErrors = mutableListOf<Pair<String, Throwable>>()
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
    fun `delayed session can still request play and caps at five attempts`() {
        val controller = controller()
        controller.mark(SPOTIFY)
        nowMs = 10_000L
        controller.evaluate(session())
        assertEquals(1, playRequests)

        repeat(4) { index ->
            nowMs += 3_000L
            controller.evaluate(session())
            assertEquals(index + 2, playRequests)
        }

        nowMs += 3_000L
        controller.evaluate(session())
        assertEquals(5, playRequests)
    }

    @Test
    fun `new launch for same package resets attempts and deadline`() {
        val controller = controller()
        controller.mark(SPOTIFY)
        controller.evaluate(session())
        assertEquals(1, playRequests)

        nowMs = 20_000L
        controller.mark(SPOTIFY)
        controller.evaluate(session())
        assertEquals(2, playRequests)
        assertTrue(controller.hasPendingRequests())

        nowMs = 49_999L
        assertTrue(controller.expire().isEmpty())
        assertTrue(controller.hasPendingRequests())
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
    fun `request expires at thirty seconds`() {
        val controller = controller()
        controller.mark(SPOTIFY)
        nowMs = 30_000L

        controller.evaluate(session())

        assertFalse(controller.hasPendingRequests())
        assertEquals(0, playRequests)
    }

    @Test
    fun `manual cancellation prevents late readiness and reports ageMs with diagnostic token`() {
        nowMs = 1_000L
        val controller = controller(diagnosticToken = 4L)
        controller.mark(SPOTIFY)
        nowMs = 3_500L

        assertTrue(controller.cancel(SPOTIFY, "manual_cancel"))
        controller.evaluate(session(playing = true))

        assertTrue(ready.isEmpty())
        assertTrue(diagnostics.any { it.contains("reason=manual_cancel") && it.contains("ageMs=2500") })
        assertFalse(diagnostics.any { it.contains("elapsedMs=") })
    }

    @Test
    fun `pending request expires without an active session and logs ageMs`() {
        nowMs = 5_000L
        val controller = controller(diagnosticToken = 7L)
        controller.mark(SPOTIFY)
        nowMs = 35_000L

        assertEquals(listOf(SPOTIFY), controller.expire())
        assertFalse(controller.hasPendingRequests())
        assertTrue(diagnostics.single().contains("reason=expired"))
        assertTrue(diagnostics.single().contains("ageMs=30000"))
        assertFalse(diagnostics.single().contains("elapsedMs="))
    }

    @Test
    fun `expire and cancel remain silent without a diagnostic session`() {
        val controller = controller(diagnosticToken = null)
        controller.mark(SPOTIFY)
        assertTrue(controller.cancel(SPOTIFY, "manual_cancel"))

        controller.mark(SPOTIFY)
        nowMs = 30_000L
        assertEquals(listOf(SPOTIFY), controller.expire())

        assertTrue(diagnostics.isEmpty())
    }

    @Test
    fun `decision diagnostics remain disabled without a diagnostic session`() {
        val controller = controller(diagnosticToken = null)
        controller.mark(SPOTIFY)

        controller.evaluate(session())

        assertTrue(diagnostics.isEmpty())
    }

    @Test
    fun `requestPlay failure is reported to error callback`() {
        val failure = IllegalStateException("binder dead")
        val controller = controller()
        controller.mark(SPOTIFY)

        controller.evaluate(
            MusicAutoResumeSession(
                packageName = SPOTIFY,
                playingOrBuffering = false,
                playAllowed = true,
                radioActive = false,
                requestPlay = { throw failure }
            )
        )

        assertEquals(listOf(SPOTIFY to failure), playErrors)
    }

    @Test
    fun `negative clock delta expires pending request in expire and evaluate`() {
        nowMs = 5_000L
        val controller = controller(diagnosticToken = 9L)
        controller.mark(SPOTIFY)
        nowMs = 4_999L

        assertEquals(listOf(SPOTIFY), controller.expire())
        assertFalse(controller.hasPendingRequests())

        nowMs = 5_000L
        controller.mark(SPOTIFY)
        nowMs = 4_999L
        controller.evaluate(session())
        assertFalse(controller.hasPendingRequests())
        assertEquals(0, playRequests)
    }

    @Test
    fun `mark replaces previous pending package`() {
        val controller = controller()
        controller.mark(SPOTIFY)
        controller.mark(OTHER_PLAYER)

        controller.evaluate(session(packageName = SPOTIFY))
        assertEquals(0, playRequests)

        controller.evaluate(session(packageName = OTHER_PLAYER))
        assertEquals(1, playRequests)
    }

    private fun controller(diagnosticToken: Long? = null) = MusicAutoResumeController(
        windowMs = 30_000L,
        retryIntervalMs = 3_000L,
        maxAttempts = 5,
        nowMs = { nowMs },
        diagnosticSessionToken = { diagnosticToken },
        onReady = ready::add,
        onDiagnostic = diagnostics::add,
        diagnosticHeartbeatMs = 60_000L,
        onPlayError = { pkg, error -> playErrors += pkg to error }
    )

    private fun session(packageName: String = SPOTIFY, playing: Boolean = false) = MusicAutoResumeSession(
        packageName = packageName,
        playingOrBuffering = playing,
        playAllowed = !playing,
        radioActive = false,
        requestPlay = { playRequests++ }
    )

    private companion object {
        const val SPOTIFY = "com.spotify.music"
        const val OTHER_PLAYER = "com.example.music"
    }
}
