package com.ruben.launcherruby.features.music.session

import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.support.v4.media.session.MediaControllerCompat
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

    @Test fun failedNativeRegistrationRetriesWithoutRepublishingSelection() {
        var attempts = 0
        val selected = mutableListOf<MediaSession.Token?>()
        lateinit var failedCallback: MediaController.Callback
        var selectedToken: MediaSession.Token? = null
        withSessions(includeAlternate = false, onSelection = { selected += it }, beforeRegisterNative = { controller, callback ->
            if (controller.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) == "Radio station" || controller.sessionToken == selectedToken) {
                selectedToken = controller.sessionToken
                attempts++
                if (attempts == 1) {
                    failedCallback = callback
                    // Reproduce OEM failure after partial registration, requiring cleanup.
                    controller.registerCallback(callback, Handler(Looper.getMainLooper()))
                    throw IllegalStateException("registration failed")
                }
            }
        }) { radio, _, connection, publications ->
            onMain {
                assertEquals(listOf(radio.sessionToken), selected)
                radio.setMetadata(metadata("Changed during registration gap"))
            }
            await {
                attempts == 2 && connection.snapshot.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) ==
                    "Changed during registration gap"
            }
            onMain {
                assertEquals(listOf(radio.sessionToken), selected)
                failedCallback.onMetadataChanged(metadata("Stale failed callback"))
                assertEquals("Changed during registration gap", connection.snapshot.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE))
                assertEquals(1, publications.size)
                radio.setMetadata(metadata("Recovered song"))
            }
            await {
                publications.size == 2 &&
                    connection.snapshot.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) == "Recovered song"
            }
            onMain {
                assertEquals(listOf(radio.sessionToken), selected)
                assertEquals(2, attempts)
            }
        }
    }

    @Test fun compatRetryKeepsTheWorkingNativeSubscription() {
        var compatAttempts = 0
        var nativeAttempts = 0
        withSessions(includeAlternate = false, beforeRegisterNative = { controller, _ ->
            if (controller.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE) == "Radio station") nativeAttempts++
        }, beforeRegisterCompat = { _, _ ->
            compatAttempts++
            if (compatAttempts == 1) throw IllegalStateException("compat registration failed")
        }) { radio, _, _, publications ->
            await { compatAttempts == 2 }
            onMain {
                assertEquals(1, nativeAttempts)
                assertEquals(1, publications.size)
                radio.setMetadata(metadata("Native callback survived"))
            }
            await { publications.size == 2 }
        }
    }

    @Test fun persistentFailureHasBoundedRetriesAndStopCancelsPendingRetry() {
        var attempts = 0
        withSessions(includeAlternate = false, beforeRegisterCompat = { _, _ ->
            attempts++
            throw IllegalStateException("persistent failure")
        }) { _, _, connection, publications ->
            onMain {
                val refresh = connection.javaClass.getDeclaredField("selectionRefresh")
                    .apply { isAccessible = true }.get(connection) as Runnable
                repeat(3) { refresh.run() }
                assertEquals(4, attempts)
                assertEquals(1, publications.size)
                assertNull(connection.javaClass.getDeclaredField("compatCallback").apply { isAccessible = true }.get(connection))
            }
            SystemClock.sleep(1200)
            onMain { assertEquals(4, attempts) }
        }
    }

    @Test fun stopCancelsTheFirstScheduledRecovery() {
        var attempts = 0
        withSessions(includeAlternate = false, beforeRegisterCompat = { _, _ ->
            attempts++
            throw IllegalStateException("registration failed")
        }) { _, _, connection, _ ->
            onMain {
                val refresh = connection.javaClass.getDeclaredField("selectionRefresh")
                    .apply { isAccessible = true }.get(connection) as Runnable
                assertEquals(1, attempts)
                connection.stop()
                assertNull(connection.javaClass.getDeclaredField("compatCallback").apply { isAccessible = true }.get(connection))
                refresh.run()
                assertEquals(1, attempts)
            }
            SystemClock.sleep(1200)
            onMain { assertEquals(1, attempts) }
        }
    }

    private var preferredToken: MediaSession.Token? = null
    private var selections = 0

    private fun withSessions(
        bothPlaying: Boolean = false,
        includeAlternate: Boolean = true,
        onSelection: (MediaSession.Token?) -> Unit = {},
        beforeRegisterNative: (MediaController, MediaController.Callback) -> Unit = { _, _ -> },
        beforeRegisterCompat: (MediaControllerCompat, MediaControllerCompat.Callback) -> Unit = { _, _ -> },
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
                onControllerChanged = {
                    publications += it?.sessionToken
                    onSelection(it?.sessionToken)
                },
                onMetadataChanged = { publications += it?.sessionToken },
                onPlaybackChanged = {}, onQueueChanged = {}, onShuffleChanged = {}, onRepeatChanged = {},
                registerNative = { controller, callback ->
                    beforeRegisterNative(controller, callback)
                    controller.registerCallback(callback, Handler(Looper.getMainLooper()))
                },
                registerCompat = { controller, callback ->
                    beforeRegisterCompat(controller, callback)
                    controller.registerCallback(callback, Handler(Looper.getMainLooper()))
                }
            )
            // Supply one fixed list without relying on permission grants or unrelated OEM sessions.
            connection.javaClass.getDeclaredField("isStarted").apply { isAccessible = true }.setBoolean(connection, true)
            val candidates = buildList {
                add(MediaController(context, radio.sessionToken))
                if (includeAlternate) add(MediaController(context, spotify.sessionToken))
            }
            connection.javaClass.getDeclaredMethod("connect", List::class.java).apply { isAccessible = true }
                .invoke(connection, candidates)
        }
        try {
            val candidateRead = connection.javaClass.getDeclaredField("candidateRead").apply { isAccessible = true }
            await { connection.activeController?.sessionToken == radio.sessionToken && candidateRead.get(connection) == null }
            test(radio, spotify, connection, publications)
        }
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
        fail("Session callback or selection did not arrive before the deadline")
    }
}
