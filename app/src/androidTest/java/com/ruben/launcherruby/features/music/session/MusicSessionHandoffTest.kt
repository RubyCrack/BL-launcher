package com.ruben.launcherruby.features.music.session

import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.notifications.NotificationReceiver
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Uses real Binder callbacks while holding the session list fixed during the handoff. */
@RunWith(AndroidJUnit4::class)
class MusicSessionHandoffTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun pausedExistingSessionCanTakeOverWithoutAnActiveSessionListChange() = withSessions { radio, spotify, connection, publications ->
        onMain {
            radio.setPlaybackState(playback(PlaybackState.STATE_PAUSED))
            spotify.setPlaybackState(playback(PlaybackState.STATE_PLAYING))
        }
        await { connection.activeController?.sessionToken == spotify.sessionToken }
        onMain {
            assertEquals(spotify.sessionToken, connection.activeController?.sessionToken)
            assertEquals("Spotify song", connection.activeController?.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE))
            assertEquals(spotify.sessionToken, publications.last())
        }
        // Late metadata from the retired radio must not be published through the chosen session.
        val count = publications.size
        onMain { radio.setMetadata(metadata("Late radio title")) }
        SystemClock.sleep(200)
        onMain { assertEquals(count, publications.size) }
    }

    @Test fun explicitSelectionReevaluatesTwoAlreadyPlayingSessions() = withSessions(bothPlaying = true) { _, spotify, connection, publications ->
        onMain {
            preferredToken = spotify.sessionToken
            connection.refreshSelection()
        }
        await { connection.activeController?.sessionToken == spotify.sessionToken }
        onMain { assertEquals(spotify.sessionToken, publications.last()) }
    }

    @Test fun stopRejectsCandidatePlaybackEventsAndClearsRetainedControllers() = withSessions { _, spotify, connection, publications ->
        onMain { connection.stop() }
        val count = publications.size
        onMain { spotify.setPlaybackState(playback(PlaybackState.STATE_PLAYING)) }
        SystemClock.sleep(200)
        onMain {
            assertNull(connection.activeController)
            assertEquals(count, publications.size)
            assertTrue(connection.javaClass.getDeclaredField("candidates").apply { isAccessible = true }
                .get(connection).let { it as List<*> }.isEmpty())
            assertTrue(connection.javaClass.getDeclaredField("candidateCallbacks").apply { isAccessible = true }
                .get(connection).let { it as Map<*, *> }.isEmpty())
        }
    }

    @Test fun destroyingTheSelectedSessionSelectsAnExistingAlternative() = withSessions { radio, spotify, connection, _ ->
        onMain { radio.release() }
        await { connection.activeController?.sessionToken == spotify.sessionToken }
    }

    @Test fun positionUpdatesWithTheSamePlaybackStatusDoNotReselect() = withSessions { radio, _, _, _ ->
        val count = selections
        onMain {
            repeat(20) { position ->
                radio.setPlaybackState(PlaybackState.Builder()
                    .setState(PlaybackState.STATE_PLAYING, position * 1000L, 1f).build())
            }
        }
        SystemClock.sleep(200)
        onMain { assertEquals(count, selections) }
    }

    private var preferredToken: MediaSession.Token? = null
    private var selections = 0

    private fun withSessions(
        bothPlaying: Boolean = false,
        test: (MediaSession, MediaSession, MusicSessionConnectionController, MutableList<MediaSession.Token?>) -> Unit
    ) {
        lateinit var radio: MediaSession
        lateinit var spotify: MediaSession
        lateinit var connection: MusicSessionConnectionController
        val publications = mutableListOf<MediaSession.Token?>()
        onMain {
            radio = MediaSession(context, "handoff-radio").apply {
                setMetadata(metadata("Radio station"))
                setPlaybackState(playback(PlaybackState.STATE_PLAYING))
            }
            spotify = MediaSession(context, "handoff-spotify").apply {
                setMetadata(metadata("Spotify song"))
                setPlaybackState(playback(if (bothPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED))
            }
            preferredToken = radio.sessionToken
            selections = 0
            connection = MusicSessionConnectionController(
                context, ComponentName(context, NotificationReceiver::class.java), Handler(Looper.getMainLooper()),
                selectController = { candidates ->
                    selections++
                    candidates.firstOrNull { it.sessionToken == preferredToken && it.playbackState?.state == PlaybackState.STATE_PLAYING }
                        ?: candidates.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
                        ?: candidates.firstOrNull()
                },
                onControllerChanged = { publications += it?.sessionToken },
                onMetadataChanged = { publications += it?.sessionToken },
                onPlaybackChanged = {}, onQueueChanged = {}, onShuffleChanged = {}, onRepeatChanged = {}
            )
            // Supply one fixed list without relying on permission grants or unrelated OEM sessions.
            connection.javaClass.getDeclaredField("isStarted").apply { isAccessible = true }.setBoolean(connection, true)
            connection.javaClass.getDeclaredMethod("connect", List::class.java).apply { isAccessible = true }
                .invoke(connection, listOf(MediaController(context, radio.sessionToken), MediaController(context, spotify.sessionToken)))
            assertEquals(radio.sessionToken, connection.activeController?.sessionToken)
        }
        try { test(radio, spotify, connection, publications) }
        finally { onMain { connection.stop(); radio.release(); spotify.release() } }
    }

    private fun playback(state: Int) = PlaybackState.Builder().setState(state, 0, 1f).build()
    private fun metadata(title: String) = MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).build()
    private fun onMain(block: () -> Unit) = instrumentation.runOnMainSync(block)
    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 2500
        var matched = false
        while (SystemClock.uptimeMillis() < deadline) {
            onMain { matched = condition() }
            if (matched) return
            SystemClock.sleep(20)
        }
        fail("The existing Spotify session never replaced the radio session")
    }
}
