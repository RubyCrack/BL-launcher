package com.ruben.launcherruby.features.music

import android.app.Application
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Looper
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.queue.NextTrack
import com.ruben.launcherruby.features.music.queue.QueueTrack
import com.ruben.launcherruby.features.music.session.MusicSessionSnapshot
import com.ruben.launcherruby.hardware.jancar.media.JancarMediaSourceClient
import com.ruben.launcherruby.hardware.jancar.media.MediaSourceCatalog
import io.mockk.every
import io.mockk.mockk
import io.mockk.spyk
import io.mockk.verify
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MusicManagerNextTrackContractTest {
    private val context = RuntimeEnvironment.getApplication()
    private lateinit var manager: MusicManager
    private lateinit var primarySession: MediaSession
    private lateinit var secondarySession: MediaSession
    private lateinit var radioSession: MediaSession
    private lateinit var primaryController: MediaController
    private lateinit var secondaryController: MediaController
    private lateinit var radioController: MediaController
    private lateinit var sourceFlow: MutableStateFlow<Int>
    private var originalSource = MediaSourceCatalog.SOURCE_NONE

    @Suppress("UNCHECKED_CAST")
    @Before
    fun setUp() {
        sourceFlow = field(JancarMediaSourceClient, "_source") as MutableStateFlow<Int>
        originalSource = sourceFlow.value
        sourceFlow.value = MediaSourceCatalog.SOURCE_NONE

        manager = MusicManager(context, ProfilePrefsManager(context))
        setField(manager, "paquetePreferidoCache", MusicPreferredPackageCache({ "player" }, {}))

        primarySession = MediaSession(context, "next-track-primary")
        secondarySession = MediaSession(context, "next-track-secondary")
        radioSession = MediaSession(context, "next-track-radio")
        primaryController = spyk(MediaController(context, primarySession.sessionToken)) {
            every { packageName } returns "com.spotify.music"
            every { queue } returns emptyList()
        }
        secondaryController = spyk(MediaController(context, secondarySession.sessionToken)) {
            every { packageName } returns "com.spotify.music"
            every { queue } returns emptyList()
        }
        radioController = spyk(MediaController(context, radioSession.sessionToken)) {
            every { packageName } returns "com.mytuner.radio"
            every { queue } returns emptyList()
        }
        val connection = (field(manager, "sessionConnectionController\$delegate") as Lazy<*>).value!!
        setField(connection, "activeController", primaryController)
    }

    @After
    fun tearDown() {
        manager.liberar()
        primarySession.release()
        secondarySession.release()
        radioSession.release()
        sourceFlow.value = originalSource
    }

    @Test
    fun seekReadsAndSendsOffMainAndDropsAReplyFromAReplacedSession() = runBlocking {
        val metadata = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, "track")
            .putString(MediaMetadata.METADATA_KEY_TITLE, "Track")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, 60_000L)
            .build()
        val playback = PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_SEEK_TO)
            .setState(PlaybackState.STATE_PAUSED, 0L, 0f)
            .build()
        val snapshot = MusicSessionSnapshot(metadata, playback)
        val connection = (field(manager, "sessionConnectionController\$delegate") as Lazy<*>).value!!
        setField(connection, "snapshot", snapshot)
        publish(snapshot)
        every { primaryController.metadata } answers {
            check(Looper.myLooper() != Looper.getMainLooper())
            metadata
        }
        every { primaryController.playbackState } returns playback
        val backend = mockk<MusicTransportController.Backend>(relaxed = true)
        every { backend.seekCommand(15_000L) } answers {
            check(Looper.myLooper() == Looper.getMainLooper())
            return@answers {
                check(Looper.myLooper() != Looper.getMainLooper())
                true
            }
        }
        setField(manager, "transportController", MusicTransportController(backend, 600L) { 0L })
        val expected = manager.state.value
        assertTrue(manager.seekTo(15_000L, expected))

        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        every { primaryController.metadata } answers {
            entered.complete(Unit)
            check(release.await(3, TimeUnit.SECONDS))
            metadata
        }
        val seek = async { manager.seekTo(20_000L, expected) }
        try {
            withTimeout(2_000L) { entered.await() }
            switchController(secondaryController)
        } finally {
            release.countDown()
        }
        assertFalse(seek.await())
        verify(exactly = 1) { backend.seekCommand(any()) }

        // Live playback without ACTION_SEEK_TO must block seek even if the cached compat action still permits it,
        // while preserving unrelated compat actions in the snapshot.
        val noSeekPlayback = PlaybackState.Builder()
            .setActions(0L)
            .setState(PlaybackState.STATE_PAUSED, 0L, 0f)
            .build()
        val compatActions = PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_PLAY or PlaybackState.ACTION_SKIP_TO_NEXT
        val compatSeekSnapshot = snapshot.copy(compatActions = compatActions)
        assertEquals(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_SKIP_TO_NEXT,
            compatSeekSnapshot.copy(playback = noSeekPlayback).actions)
        assertEquals(PlaybackState.ACTION_SEEK_TO or PlaybackState.ACTION_PLAY,
            snapshot.copy(compatActions = PlaybackState.ACTION_PLAY).actions)
        switchController(primaryController)
        setField(connection, "snapshot", compatSeekSnapshot)
        publish(compatSeekSnapshot)
        every { primaryController.metadata } returns metadata
        every { primaryController.playbackState } returns noSeekPlayback
        assertFalse(manager.seekTo(10_000L, manager.state.value))
        verify(exactly = 1) { backend.seekCommand(any()) }

        // Converse race: live playback with ACTION_SEEK_TO succeeds and updates connection.snapshot so a
        // subsequent refresh does not revert soportaSeek back to false.
        val staleNoSeekSnapshot = snapshot.copy(playback = noSeekPlayback, compatActions = 0L)
        every { backend.seekCommand(12_000L) } answers {
            check(Looper.myLooper() == Looper.getMainLooper())
            return@answers { true }
        }
        setField(connection, "snapshot", staleNoSeekSnapshot)
        every { primaryController.playbackState } returns playback
        assertTrue(manager.seekTo(12_000L, manager.state.value))
        verify(exactly = 1) { backend.seekCommand(12_000L) }
        publish(field(connection, "snapshot") as MusicSessionSnapshot)
        assertTrue(manager.state.value.soportaSeek)

        every { primaryController.playbackState } returnsMany listOf(playback, noSeekPlayback)
        val rejectedSend = mockk<() -> Boolean>(relaxed = true)
        every { backend.seekCommand(13_000L) } returns rejectedSend
        assertFalse(manager.seekTo(13_000L, manager.state.value))
        verify(exactly = 1) { backend.seekCommand(13_000L) }
        verify(exactly = 0) { rejectedSend() }
    }

    @Test
    fun nextTrackPublishesFromQueueAndClearsOnSessionChangeRadioAndRelease() {
        val metadata = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, "track-1")
            .putString(MediaMetadata.METADATA_KEY_TITLE, "Track 1")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, "Artist 1")
            .build()
        val playback = PlaybackState.Builder()
            .setState(PlaybackState.STATE_PLAYING, 0L, 1f)
            .setActiveQueueItemId(1L)
            .build()
        val queue = listOf(
            QueueTrack(queueId = 1L, mediaId = "track-1", title = "Track 1", artist = "Artist 1"),
            QueueTrack(queueId = 2L, mediaId = "track-2", title = "Track 2", artist = "Artist 2")
        )

        publish(MusicSessionSnapshot(metadata = metadata, playback = playback, queue = queue))
        assertEquals(NextTrack("Track 2", "Artist 2"), manager.state.value.nextTrack)

        // Switching to a radio profile clears any cached nextTrack even with a populated queue.
        switchController(radioController)
        publish(MusicSessionSnapshot(metadata = metadata, playback = playback, queue = queue))
        assertNull(manager.state.value.nextTrack)

        // Switching back to a music session resolves nextTrack again, and a second controller clears cache.
        switchController(primaryController)
        publish(MusicSessionSnapshot(metadata = metadata, playback = playback, queue = queue))
        assertEquals(NextTrack("Track 2", "Artist 2"), manager.state.value.nextTrack)

        switchController(secondaryController)
        publish(MusicSessionSnapshot(metadata = metadata, playback = playback, queue = emptyList()))
        assertNull(manager.state.value.nextTrack)

        // Releasing MusicManager clears both cached resolver state and published state.
        switchController(primaryController)
        publish(MusicSessionSnapshot(metadata = metadata, playback = playback, queue = queue))
        assertEquals(NextTrack("Track 2", "Artist 2"), manager.state.value.nextTrack)

        manager.liberar()
        assertNull(manager.state.value.nextTrack)
    }

    private fun switchController(controller: MediaController) {
        val connection = (field(manager, "sessionConnectionController\$delegate") as Lazy<*>).value!!
        setField(connection, "activeController", controller)
        MusicManager::class.java.getDeclaredMethod("onSessionControllerChanged", MediaController::class.java)
            .apply { isAccessible = true }
            .invoke(manager, controller)
    }

    private fun publish(snapshot: MusicSessionSnapshot) {
        val generation = (field(manager, "lifecycleGeneration") as AtomicLong).get()
        MusicManager::class.java.getDeclaredMethod(
            "publicarEstado",
            Long::class.javaPrimitiveType,
            MusicSessionSnapshot::class.java
        ).apply { isAccessible = true }.invoke(manager, generation, snapshot)
    }

    private fun field(target: Any, name: String): Any? =
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)

    private fun setField(target: Any, name: String, value: Any?) {
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
    }
}
