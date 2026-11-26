package com.ruben.launcherruby.features.music.session

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.media.MediaDescription
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.os.Handler
import android.os.Looper
import com.ruben.launcherruby.hardware.canbus.diagnostics.CanBusDiagnosticLogger
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.spyk
import io.mockk.unmockkObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@OptIn(ExperimentalCoroutinesApi::class)
class MusicSessionConnectionControllerContractTest {

    @Test
    fun connectionPublishesInitialAndSubsequentQueueChanges() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val context = RuntimeEnvironment.getApplication()
        val session = MediaSession(context, "queue-contract")
        val controller = MediaController(context, session.sessionToken)
        val queueNotifications = mutableListOf<MediaController?>()
        val initialQueuePublished = CountDownLatch(1)
        lateinit var registeredCallback: MediaController.Callback
        val connection = MusicSessionConnectionController(
            context = context,
            notificationListenerComponent = ComponentName(context, "Listener"),
            mainHandler = Handler(Looper.getMainLooper()),
            selectController = { it.firstOrNull() },
            onControllerChanged = {},
            onMetadataChanged = {},
            onPlaybackChanged = {},
            onQueueChanged = {
                queueNotifications += it
                initialQueuePublished.countDown()
            },
            onShuffleChanged = {},
            onRepeatChanged = {},
            registerNative = { _, callback -> registeredCallback = callback },
            registerCompat = { _, _ -> }
        )
        try {
            connection.javaClass.getDeclaredMethod("connect", List::class.java)
                .apply { isAccessible = true }
                .invoke(connection, listOf(controller))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (initialQueuePublished.count > 0 && System.nanoTime() < deadline) {
                runCurrent()
                if (initialQueuePublished.count > 0) initialQueuePublished.await(5, TimeUnit.MILLISECONDS)
            }
            runCurrent()
            assertTrue(initialQueuePublished.await(0, TimeUnit.MILLISECONDS))
            assertEquals(listOf<MediaController?>(controller), queueNotifications)

            val item = MediaSession.QueueItem(
                MediaDescription.Builder().setMediaId("id-1").setTitle("Track 1").build(),
                1L
            )
            registeredCallback.onQueueChanged(mutableListOf(item))
            assertEquals(2, queueNotifications.size)
            assertEquals("Track 1", connection.snapshot.queue.single().title)

            connection.stop()
            registeredCallback.onQueueChanged(mutableListOf())
            assertEquals(2, queueNotifications.size)
        } finally {
            connection.stop()
            session.release()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun synchronousRefreshSelectionDoesNotBurnCallbackRetryBudget() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val context = RuntimeEnvironment.getApplication()
        val session = MediaSession(context, "refresh-retry-budget")
        val controller = MediaController(context, session.sessionToken)
        var compatAttempts = 0
        val selected = CountDownLatch(1)
        val connection = MusicSessionConnectionController(
            context = context,
            notificationListenerComponent = ComponentName(context, "Listener"),
            mainHandler = Handler(Looper.getMainLooper()),
            selectController = { it.firstOrNull() },
            onControllerChanged = { if (it != null) selected.countDown() },
            onMetadataChanged = {},
            onPlaybackChanged = {},
            onQueueChanged = {},
            onShuffleChanged = {},
            onRepeatChanged = {},
            registerNative = { _, _ -> },
            registerCompat = { _, _ ->
                compatAttempts++
                throw IllegalStateException("compat failed")
            }
        )
        try {
            connection.javaClass.getDeclaredField("isStarted").apply { isAccessible = true }
                .setBoolean(connection, true)
            connection.javaClass.getDeclaredMethod("connect", List::class.java)
                .apply { isAccessible = true }
                .invoke(connection, listOf(controller))
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (selected.count > 0 && System.nanoTime() < deadline) {
                runCurrent()
                if (selected.count > 0) selected.await(5, TimeUnit.MILLISECONDS)
            }
            runCurrent()
            assertTrue(selected.await(0, TimeUnit.MILLISECONDS))

            val retriesField = connection.javaClass.getDeclaredField("callbackRetries")
                .apply { isAccessible = true }
            assertEquals(1, retriesField.getInt(connection))

            repeat(5) { connection.refreshSelection() }
            assertEquals(1, retriesField.getInt(connection))

            val selectionRefresh = connection.javaClass.getDeclaredField("selectionRefresh")
                .apply { isAccessible = true }
                .get(connection) as Runnable
            val warming = Job()
            try {
                connection.javaClass.getDeclaredField("candidateRead").apply { isAccessible = true }
                    .set(connection, warming)
                repeat(3) { selectionRefresh.run() }
            } finally {
                warming.cancel()
            }
            assertEquals(3, retriesField.getInt(connection))
            assertTrue(compatAttempts >= 9)
        } finally {
            connection.stop()
            session.release()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun discoverySecurityExceptionIsLoggedWithoutCrashing() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val baseContext = RuntimeEnvironment.getApplication()
        val manager = mockk<MediaSessionManager>(relaxed = true)
        every { manager.getActiveSessions(any()) } throws SecurityException("listener revoked")
        val wrappedContext = spyk(baseContext)
        every { wrappedContext.applicationContext } returns wrappedContext
        every { wrappedContext.getSystemService(Context.MEDIA_SESSION_SERVICE) } returns manager
        val logged = mutableListOf<String>()
        mockkObject(CanBusDiagnosticLogger)
        every { CanBusDiagnosticLogger.isAcceptingEvents } returns true
        every { CanBusDiagnosticLogger.log(any()) } answers { logged += firstArg<String>() }

        val connection = MusicSessionConnectionController(
            context = wrappedContext,
            notificationListenerComponent = ComponentName(baseContext, "Listener"),
            mainHandler = Handler(Looper.getMainLooper()),
            selectController = { it.firstOrNull() },
            onControllerChanged = {},
            onMetadataChanged = {},
            onPlaybackChanged = {},
            onQueueChanged = {},
            onShuffleChanged = {},
            onRepeatChanged = {}
        )
        try {
            connection.start()
            val job = connection.javaClass.getDeclaredField("discoveryJob")
                .apply { isAccessible = true }
                .get(connection) as Job
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
            while (job.isActive && System.nanoTime() < deadline) {
                runCurrent()
                Thread.sleep(5)
            }
            runCurrent()
            assertFalse(job.isActive)
            assertTrue(connection.isStarted)
            assertTrue(logged.any { it.contains("MUSIC_DISCOVERY_DENIED") && it.contains("listener revoked") })
        } finally {
            connection.stop()
            unmockkObject(CanBusDiagnosticLogger)
            Dispatchers.resetMain()
        }
    }
}
