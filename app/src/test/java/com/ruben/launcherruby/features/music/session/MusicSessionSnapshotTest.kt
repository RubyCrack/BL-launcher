package com.ruben.launcherruby.features.music.session

import android.app.Application
import android.content.ComponentName
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.os.Handler
import android.os.Looper
import io.mockk.every
import io.mockk.spyk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class MusicSessionSnapshotTest {
    @Test fun slowFirstCandidateDoesNotHoldBackReadySessionAndStillGetsFinalPriority() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val context = RuntimeEnvironment.getApplication()
        val slowSession = MediaSession(context, "slow")
        val fastSession = MediaSession(context, "fast")
        val slow = spyk(MediaController(context, slowSession.sessionToken))
        val fast = MediaController(context, fastSession.sessionToken)
        val release = CountDownLatch(1)
        every { slow.playbackState } answers {
            check(release.await(5, TimeUnit.SECONDS))
            null
        }
        var seededController: MediaController? = null
        val connection = MusicSessionConnectionController(
            context, ComponentName(context, "Listener"), Handler(Looper.getMainLooper()),
            selectController = { it.firstOrNull() },
            onControllerChanged = {}, onMetadataChanged = {}, onPlaybackChanged = {}, onQueueChanged = {},
            onShuffleChanged = {}, onRepeatChanged = {},
            onSnapshotSeeded = { seededController = it },
            registerNative = { controller, _ ->
                if (controller === slow) assertEquals(0L, release.count)
            }, registerCompat = { _, _ -> }
        )
        try {
            connection.javaClass.getDeclaredMethod("connect", List::class.java).apply { isAccessible = true }
                .invoke(connection, listOf(slow, fast))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (connection.activeController == null && System.nanoTime() < deadline) {
                runCurrent()
                Thread.sleep(5)
            }
            runCurrent()
            assertSame(fast, connection.activeController)
            release.countDown()
            while ((connection.activeController !== slow || seededController !== slow) && System.nanoTime() < deadline) {
                runCurrent()
                Thread.sleep(5)
            }
            runCurrent()
            assertSame(slow, connection.activeController)
            assertSame(slow, seededController)
        } finally {
            release.countDown()
            connection.stop()
            slowSession.release()
            fastSession.release()
            Dispatchers.resetMain()
        }
    }

    @Test fun lateInitialMetadataCannotOverwriteTheCallbackOnMain() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val context = RuntimeEnvironment.getApplication()
        val session = MediaSession(context, "snapshot")
        val remote = spyk(MediaController(context, session.sessionToken))
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val stale = MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "stale").build()
        val current = MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "current").build()
        every { remote.metadata } answers {
            check(Looper.myLooper() != Looper.getMainLooper())
            entered.countDown()
            check(release.await(3, TimeUnit.SECONDS))
            stale
        }
        var seeded = false
        lateinit var callback: MediaController.Callback
        val connection = MusicSessionConnectionController(
            context, ComponentName(context, "Listener"), Handler(Looper.getMainLooper()),
            selectController = { it.firstOrNull() },
            onControllerChanged = {}, onMetadataChanged = {}, onPlaybackChanged = {}, onQueueChanged = {},
            onShuffleChanged = {}, onRepeatChanged = {}, onSnapshotSeeded = { seeded = true },
            registerNative = { _, registered -> callback = registered }, registerCompat = { _, _ -> }
        )
        try {
            connection.javaClass.getDeclaredMethod("connect", List::class.java).apply { isAccessible = true }
                .invoke(connection, listOf(remote))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (entered.count > 0 && System.nanoTime() < deadline) {
                runCurrent()
                if (entered.count > 0) entered.await(5, TimeUnit.MILLISECONDS)
            }
            runCurrent()
            assertEquals(0L, entered.count)
            callback.onMetadataChanged(current)
            release.countDown()
            while (!seeded && System.nanoTime() < deadline) {
                runCurrent()
                if (!seeded) Thread.sleep(5)
            }
            runCurrent()
            assertTrue(seeded)
            assertSame(current, connection.snapshot.metadata)
        } finally {
            release.countDown()
            connection.stop()
            session.release()
            Dispatchers.resetMain()
        }
    }

    @Test fun warmingFailureRecoversWithoutAChangeToTheActiveSessionList() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val context = RuntimeEnvironment.getApplication()
        val session = MediaSession(context, "warming retry")
        val remote = spyk(MediaController(context, session.sessionToken))
        val reads = AtomicInteger()
        every { remote.playbackState } answers {
            if (reads.incrementAndGet() <= 2) error("Read failed")
            null
        }
        var observedEmptySelection = false
        val selected = CountDownLatch(1)
        val connection = MusicSessionConnectionController(
            context, ComponentName(context, "Listener"), Handler(Looper.getMainLooper()),
            selectController = {
                if (it.isEmpty()) observedEmptySelection = true
                it.firstOrNull()
            },
            onControllerChanged = { if (it != null) selected.countDown() }, onMetadataChanged = {}, onPlaybackChanged = {}, onQueueChanged = {},
            onShuffleChanged = {}, onRepeatChanged = {}, registerNative = { _, _ -> }, registerCompat = { _, _ -> }
        )
        try {
            connection.javaClass.getDeclaredMethod("connect", List::class.java).apply { isAccessible = true }
                .invoke(connection, listOf(remote))
            var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (!observedEmptySelection && System.nanoTime() < deadline) {
                runCurrent()
                if (!observedEmptySelection) Thread.sleep(5)
            }
            assertTrue(observedEmptySelection)
            assertNull(connection.activeController)

            advanceTimeBy(1_001L)
            deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (connection.activeController == null && System.nanoTime() < deadline) {
                runCurrent()
                if (reads.get() < 3) advanceTimeBy(100L)
                if (connection.activeController == null) selected.await(5, TimeUnit.MILLISECONDS)
            }
            assertTrue(reads.get() >= 3)
            assertSame(remote, connection.activeController)
        } finally {
            connection.stop()
            session.release()
            Dispatchers.resetMain()
        }
    }

    @Test fun failedSnapshotRetriesWithoutOverwritingInterveningCallback() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val context = RuntimeEnvironment.getApplication()
        val session = MediaSession(context, "snapshot retry")
        val remote = spyk(MediaController(context, session.sessionToken))
        val attempts = AtomicInteger()
        val stale = MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "stale").build()
        val current = MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "current").build()
        every { remote.metadata } answers {
            if (attempts.incrementAndGet() == 1) error("Read failed")
            stale
        }
        lateinit var callback: MediaController.Callback
        var seeded = false
        val snapshotSeeded = CountDownLatch(1)
        val connection = MusicSessionConnectionController(
            context, ComponentName(context, "Listener"), Handler(Looper.getMainLooper()),
            selectController = { it.firstOrNull() }, onControllerChanged = {}, onMetadataChanged = {},
            onPlaybackChanged = {}, onQueueChanged = {}, onShuffleChanged = {}, onRepeatChanged = {},
            onSnapshotSeeded = { seeded = true; snapshotSeeded.countDown() }, registerNative = { _, cb -> callback = cb }, registerCompat = { _, _ -> }
        )
        try {
            connection.javaClass.getDeclaredMethod("connect", List::class.java).apply { isAccessible = true }
                .invoke(connection, listOf(remote))
            var deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (attempts.get() < 1 && System.nanoTime() < deadline) { runCurrent(); Thread.sleep(5) }
            runCurrent()
            callback.onMetadataChanged(current)
            deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (!seeded && System.nanoTime() < deadline) {
                runCurrent()
                if (attempts.get() < 2) advanceTimeBy(100L)
                if (!seeded) snapshotSeeded.await(5, TimeUnit.MILLISECONDS)
            }
            assertTrue(seeded)
            assertSame(current, connection.snapshot.metadata)
        } finally {
            connection.stop()
            session.release()
            Dispatchers.resetMain()
        }
    }

    @Test fun failedCandidateRegistrationRetriesAndStopsWithConnection() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val context = RuntimeEnvironment.getApplication()
        val firstSession = MediaSession(context, "selected")
        val secondSession = MediaSession(context, "candidate")
        val first = MediaController(context, firstSession.sessionToken)
        val second = MediaController(context, secondSession.sessionToken)
        var attempts = 0
        val connection = MusicSessionConnectionController(
            context, ComponentName(context, "Listener"), Handler(Looper.getMainLooper()),
            selectController = { it.firstOrNull() }, onControllerChanged = {}, onMetadataChanged = {},
            onPlaybackChanged = {}, onQueueChanged = {}, onShuffleChanged = {}, onRepeatChanged = {},
            registerNative = { controller, _ ->
                if (controller === second && ++attempts < 3) error("Registration failed")
            }, registerCompat = { _, _ -> }
        )
        try {
            connection.javaClass.getDeclaredMethod("connect", List::class.java).apply { isAccessible = true }
                .invoke(connection, listOf(first, second))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (attempts == 0 && System.nanoTime() < deadline) { runCurrent(); Thread.sleep(5) }
            runCurrent()
            advanceTimeBy(1_001L)
            runCurrent()
            advanceTimeBy(5_001L)
            runCurrent()
            assertTrue(attempts >= 3)
            connection.stop()
            val stoppedAttempts = attempts
            advanceTimeBy(10_000L)
            runCurrent()
            assertEquals(stoppedAttempts, attempts)
        } finally {
            connection.stop()
            firstSession.release()
            secondSession.release()
            Dispatchers.resetMain()
        }
    }

    @Test fun persistentCandidateFailureDoesNotRetrySelectedCallbacksAndStopCancelsRecovery() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val context = RuntimeEnvironment.getApplication()
        val firstSession = MediaSession(context, "selected retry")
        val secondSession = MediaSession(context, "candidate retry")
        val first = MediaController(context, firstSession.sessionToken)
        val second = MediaController(context, secondSession.sessionToken)
        var candidateAttempts = 0
        var selectedCompatAttempts = 0
        val connection = MusicSessionConnectionController(
            context, ComponentName(context, "Listener"), Handler(Looper.getMainLooper()),
            selectController = { it.firstOrNull() }, onControllerChanged = {}, onMetadataChanged = {},
            onPlaybackChanged = {}, onQueueChanged = {}, onShuffleChanged = {}, onRepeatChanged = {},
            registerNative = { controller, _ ->
                if (controller === second) {
                    candidateAttempts++
                    error("Candidate registration failed")
                }
            }, registerCompat = { _, _ ->
                selectedCompatAttempts++
                error("Selected registration failed")
            }
        )
        try {
            connection.javaClass.getDeclaredMethod("connect", List::class.java).apply { isAccessible = true }
                .invoke(connection, listOf(first, second))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (candidateAttempts == 0 && System.nanoTime() < deadline) { runCurrent(); Thread.sleep(5) }
            runCurrent()
            val selectedAttempts = selectedCompatAttempts
            val initialCandidateAttempts = candidateAttempts
            advanceTimeBy(1_001L)
            runCurrent()
            advanceTimeBy(10_000L)
            runCurrent()
            assertTrue(candidateAttempts > initialCandidateAttempts)
            assertEquals(selectedAttempts, selectedCompatAttempts)
            connection.stop()
            val stoppedAttempts = candidateAttempts
            advanceTimeBy(10_000L)
            runCurrent()
            assertEquals(stoppedAttempts, candidateAttempts)
        } finally {
            connection.stop()
            firstSession.release()
            secondSession.release()
            Dispatchers.resetMain()
        }
    }
}
