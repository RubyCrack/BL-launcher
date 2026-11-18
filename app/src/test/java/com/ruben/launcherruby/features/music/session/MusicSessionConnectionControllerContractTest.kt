package com.ruben.launcherruby.features.music.session

import android.app.Application
import android.content.ComponentName
import android.media.MediaDescription
import android.media.session.MediaController
import android.media.session.MediaSession
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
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
}
