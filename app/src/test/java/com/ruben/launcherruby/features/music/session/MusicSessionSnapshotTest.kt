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
            if (reads.incrementAndGet() == 1) error("First read failed")
            null
        }
        var observedEmptySelection = false
        val connection = MusicSessionConnectionController(
            context, ComponentName(context, "Listener"), Handler(Looper.getMainLooper()),
            selectController = {
                if (it.isEmpty()) observedEmptySelection = true
                it.firstOrNull()
            },
            onControllerChanged = {}, onMetadataChanged = {}, onPlaybackChanged = {}, onQueueChanged = {},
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
                if (connection.activeController == null) Thread.sleep(5)
            }
            assertSame(remote, connection.activeController)
        } finally {
            connection.stop()
            session.release()
            Dispatchers.resetMain()
        }
    }
}
