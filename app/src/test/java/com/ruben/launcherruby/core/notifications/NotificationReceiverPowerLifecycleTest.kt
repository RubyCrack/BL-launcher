package com.ruben.launcherruby.core.notifications

import android.app.Application
import android.app.Notification
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.os.Process
import android.service.notification.StatusBarNotification
import com.ruben.launcherruby.features.maps.navigation.NavigationNotificationRouter
import com.ruben.launcherruby.features.maps.navigation.NavigationState
import com.ruben.launcherruby.ui.home.memory.AndroidHomeMemoryOptimizationBackend
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class NotificationReceiverPowerLifecycleTest {

    private var activeReceiver: NotificationReceiver? = null

    @After
    fun tearDown() {
        activeReceiver?.onDestroy()
        activeReceiver = null
        NotificationReceiver.onPowerChanged(true)
        NavigationState.clear()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun powerOffClearsNavigationStateCancelsGraceExpiryAndResetsCoordinator() {
        val receiver = createConnectedReceiver()
        receiver.onNotificationPosted(mapsNotification(id = 99, title = "800 m", text = "Sigue recto"))
        receiver.onNotificationPosted(mapsNotification(id = 1, title = "300 m", text = "Gira a la izquierda"))
        assertTrue(NavigationState.state.value.active)

        // Move owner into malformed grace window so an expiry Runnable is queued.
        receiver.onNotificationRemoved(mapsNotification(id = 99, title = "800 m", text = "Sigue recto"))
        receiver.onNotificationPosted(mapsNotification(id = 99, title = "800 m", text = "Sigue recto"))
        receiver.onNotificationPosted(mapsNotification(id = 1, title = "300 m", text = "Gira a la izquierda"))
        receiver.onNotificationPosted(mapsNotification(id = 2, title = "400 m", text = "Gira a la derecha"))
        receiver.onNotificationPosted(mapsNotification(id = 2, title = null, text = "Gira a la derecha"))
        assertTrue(NavigationState.state.value.active)

        NotificationReceiver.onPowerChanged(false)

        assertFalse(NavigationState.state.value.active)

        // Advance main looper past the 15s grace window; cancelled expiry must not fire or publish.
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(20))
        assertFalse(NavigationState.state.value.active)

        // Removing the pre-sleep owner must not promote any pre-sleep fallback (coordinator was reset).
        receiver.onNotificationRemoved(mapsNotification(id = 2, title = "400 m", text = "Gira a la derecha"))
        assertFalse(NavigationState.state.value.active)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun powerOnAndScreenOnResyncActiveNavigationNotificationsSafely() = runTest {
        val active = mapsNotification(id = 2, title = "500 m", text = "Gira a la derecha en Calle Mayor")
        var currentNotifications: Array<StatusBarNotification> = arrayOf(active)
        val receiver = createConnectedReceiver { currentNotifications }.also {
            it.snapshotDispatcher = UnconfinedTestDispatcher(testScheduler)
        }
        assertTrue(NavigationState.state.value.active)
        assertEquals(NavigationState.Maneuver.TURN_RIGHT, NavigationState.state.value.maneuver)

        NotificationReceiver.onPowerChanged(false)
        assertFalse(NavigationState.state.value.active)

        // Power wake restores still-active guidance from activeNotifications.
        NotificationReceiver.onPowerChanged(true)
        assertTrue(NavigationState.state.value.active)
        assertEquals("500 m", NavigationState.state.value.distance)

        // If SecurityException occurs reading activeNotifications, wake resync does not crash.
        val receiverWithSecurityFailure = createConnectedReceiver { throw SecurityException("not bound") }.also {
            it.snapshotDispatcher = UnconfinedTestDispatcher(testScheduler)
        }
        NavigationState.publish(
            NavigationState.State(
                active = true,
                maneuver = NavigationState.Maneuver.TURN_LEFT,
                distance = "100 m",
                instruction = "Calle Sol"
            )
        )
        NotificationReceiver.onPowerChanged(true)
        advanceUntilIdle()
        assertTrue(NavigationState.state.value.active)

        // Screen-on also resyncs when no expiry is pending (e.g. notification dismissed during sleep).
        currentNotifications = emptyArray()
        receiverWithSecurityFailure.activeNotificationsProvider = { currentNotifications }
        RuntimeEnvironment.getApplication().sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(NavigationState.state.value.active)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun failedInitialSnapshotDoesNotAuthorizeMemoryCleanup() = runTest {
        val receiver = createConnectedReceiver { throw SecurityException("not bound") }.also {
            it.snapshotDispatcher = UnconfinedTestDispatcher(testScheduler)
        }
        advanceUntilIdle()
        receiver.onNotificationPosted(mapsNotification(1, "300 m", "Sigue recto"))
        assertTrue(NavigationState.state.value.active)
        assertFalse(NotificationReceiver.notificationSnapshot().inventoryReady)
        val backend = AndroidHomeMemoryOptimizationBackend(RuntimeEnvironment.getApplication())
        org.junit.Assert.assertThrows(IllegalStateException::class.java) { backend.activeNotificationPackages() }
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun failedScreenRefreshInvalidatesInventoryUntilACompleteRead() = runTest {
        val active = mapsNotification(1, "300 m", "Sigue recto")
        val receiver = createConnectedReceiver { arrayOf(active) }.also {
            it.snapshotDispatcher = UnconfinedTestDispatcher(testScheduler)
        }
        assertTrue(NotificationReceiver.notificationSnapshot().inventoryReady)
        receiver.activeNotificationsProvider = { null }
        screenOn()
        advanceUntilIdle()
        assertFalse(NotificationReceiver.notificationSnapshot().inventoryReady)
        assertTrue(NavigationState.state.value.active)
        receiver.activeNotificationsProvider = { emptyArray() }
        screenOn()
        advanceUntilIdle()
        assertTrue(NotificationReceiver.notificationSnapshot().inventoryReady)
        assertFalse(NavigationState.state.value.active)
    }

    @Test
    fun wakeReplacesStalePackagesAndMergesLiveChangesDuringRead() {
        val stale = mapsNotification(1, null, "", pkg = "old.app")
        val removed = mapsNotification(2, null, "", pkg = "removed.app")
        val posted = mapsNotification(3, null, "", pkg = "posted.app")
        val active = mapsNotification(4, null, "", pkg = "active.app")
        val receiver = createConnectedReceiver { arrayOf(stale) }
        NotificationReceiver.onPowerChanged(false)
        receiver.activeNotificationsProvider = {
            receiver.onNotificationRemoved(removed)
            receiver.onNotificationPosted(posted)
            arrayOf(active, removed)
        }
        NotificationReceiver.onPowerChanged(true)
        assertEquals(setOf("active.app", "posted.app"), NotificationReceiver.notificationSnapshot().activePackages)
    }

    private fun createConnectedReceiver(
        provider: () -> Array<StatusBarNotification>? = { emptyArray() }
    ): NotificationReceiver {
        activeReceiver?.onDestroy()
        val receiver = Robolectric.setupService(NotificationReceiver::class.java)
        receiver.snapshotDispatcher = kotlinx.coroutines.Dispatchers.Unconfined
        receiver.snapshotRead = { it() }
        receiver.activeNotificationsProvider = provider
        receiver.onListenerConnected()
        activeReceiver = receiver
        return receiver
    }

    @Test
    fun guidanceStaysClearedThroughPostsReconnectAndScreenOnUntilPowerWake() {
        val active = mapsNotification(id = 1, title = "500 m", text = "Gira a la derecha")
        val receiver = createConnectedReceiver { arrayOf(active) }
        assertTrue(NavigationState.state.value.active)

        NotificationReceiver.onPowerChanged(false)
        receiver.onNotificationPosted(active)
        assertFalse(NavigationState.state.value.active)

        createConnectedReceiver { arrayOf(active) }
        assertFalse(NavigationState.state.value.active)
        screenOn()
        assertFalse(NavigationState.state.value.active)

        NotificationReceiver.onPowerChanged(true)
        assertEquals("500 m", NavigationState.state.value.distance)
    }

    @Test
    fun screenOnKeepsTheCurrentProviderUntilItsNotificationDisappears() {
        val maps = mapsNotification(id = 1, title = "500 m", text = "Gira a la derecha")
        val waze = mapsNotification(
            id = 2, title = "800 m", text = "Sigue recto", pkg = NavigationNotificationRouter.WAZE_PACKAGE
        )
        var snapshot = arrayOf(maps, waze)
        val receiver = createConnectedReceiver { snapshot }
        assertEquals("800 m", NavigationState.state.value.distance)
        receiver.onNotificationPosted(maps)
        assertEquals("500 m", NavigationState.state.value.distance)

        screenOn()
        assertEquals("500 m", NavigationState.state.value.distance)

        snapshot = arrayOf(waze)
        screenOn()
        assertEquals("800 m", NavigationState.state.value.distance)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun callbacksDuringWakeResyncOverrideSnapshotAndKeepOtherCandidates() = runTest {
        val old = mapsNotification(id = 1, title = "500 m", text = "Gira a la derecha")
        val updated = mapsNotification(id = 1, title = "200 m", text = "Gira a la izquierda")
        val fallback = mapsNotification(id = 2, title = "800 m", text = "Sigue recto")
        val receiver = createConnectedReceiver()
        NotificationReceiver.onPowerChanged(false)
        val distances = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            NavigationState.state.collect { if (it.active) distances.add(it.distance) }
        }
        receiver.activeNotificationsProvider = {
            receiver.onNotificationPosted(updated)
            arrayOf(old, fallback)
        }

        NotificationReceiver.onPowerChanged(true)
        assertEquals(listOf("200 m"), distances)
        assertEquals("200 m", NavigationState.state.value.distance)
        receiver.onNotificationRemoved(updated)
        assertEquals("800 m", NavigationState.state.value.distance)
    }

    @Test
    fun removalDuringWakeResyncDoesNotRestoreRemovedNotification() {
        val removed = mapsNotification(id = 1, title = "500 m", text = "Gira a la derecha")
        val fallback = mapsNotification(id = 2, title = "800 m", text = "Sigue recto")
        val receiver = createConnectedReceiver()
        NotificationReceiver.onPowerChanged(false)
        receiver.activeNotificationsProvider = {
            receiver.onNotificationRemoved(removed)
            arrayOf(removed, fallback)
        }

        NotificationReceiver.onPowerChanged(true)
        assertEquals("800 m", NavigationState.state.value.distance)
    }

    @Test
    fun postDuringWakeResyncSurvivesWhenAbsentFromSnapshot() {
        val posted = mapsNotification(id = 1, title = "200 m", text = "Gira a la izquierda")
        val fallback = mapsNotification(id = 2, title = "800 m", text = "Sigue recto")
        val receiver = createConnectedReceiver()
        NotificationReceiver.onPowerChanged(false)
        receiver.activeNotificationsProvider = {
            receiver.onNotificationPosted(posted)
            arrayOf(fallback)
        }

        NotificationReceiver.onPowerChanged(true)
        assertEquals("200 m", NavigationState.state.value.distance)
        receiver.onNotificationRemoved(posted)
        assertEquals("800 m", NavigationState.state.value.distance)
    }

    @Test
    fun sleepDuringWakeResyncDiscardsSnapshot() {
        val active = mapsNotification(id = 1, title = "500 m", text = "Gira a la derecha")
        val receiver = createConnectedReceiver()
        NotificationReceiver.onPowerChanged(false)
        receiver.activeNotificationsProvider = {
            NotificationReceiver.onPowerChanged(false)
            arrayOf(active)
        }

        NotificationReceiver.onPowerChanged(true)
        assertFalse(NavigationState.state.value.active)
    }

    @Test
    fun overlappingResyncDoesNotDiscardEarlierSnapshot() {
        val active = mapsNotification(id = 1, title = "500 m", text = "Gira a la derecha")
        val receiver = createConnectedReceiver()
        NotificationReceiver.onPowerChanged(false)
        receiver.activeNotificationsProvider = {
            receiver.activeNotificationsProvider = { throw SecurityException("not bound") }
            NotificationReceiver.onPowerChanged(true)
            arrayOf(active)
        }

        NotificationReceiver.onPowerChanged(true)
        assertEquals("500 m", NavigationState.state.value.distance)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun overflowRetriesSnapshotWithoutLosingLiveUpdatesOrOtherCandidates() = runTest {
        val live = mapsNotification(id = 1, title = "200 m", text = "Gira a la izquierda")
        val fallback = mapsNotification(id = 2, title = "800 m", text = "Sigue recto")
        val receiver = createConnectedReceiver()
        receiver.snapshotDispatcher = StandardTestDispatcher(testScheduler)
        NotificationReceiver.onPowerChanged(false)
        receiver.activeNotificationsProvider = {
            receiver.activeNotificationsProvider = { arrayOf(fallback, live) }
            repeat(NAVIGATION_RESYNC_MAX_EVENTS + 1) { receiver.onNotificationPosted(live) }
            arrayOf(fallback)
        }

        NotificationReceiver.onPowerChanged(true)
        assertFalse(NotificationReceiver.notificationSnapshot().inventoryReady)
        runCurrent()
        assertEquals("200 m", NavigationState.state.value.distance)
        receiver.onNotificationRemoved(live)
        assertEquals("800 m", NavigationState.state.value.distance)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun sleepCancelsOverflowRetry() = runTest {
        val live = mapsNotification(id = 1, title = "200 m", text = "Gira a la izquierda")
        var reads = 0
        val receiver = createConnectedReceiver()
        receiver.snapshotDispatcher = StandardTestDispatcher(testScheduler)
        receiver.snapshotRead = { read -> if (reads == 0) read() else awaitCancellation() }
        NotificationReceiver.onPowerChanged(false)
        receiver.activeNotificationsProvider = {
            reads++
            repeat(NAVIGATION_RESYNC_MAX_EVENTS + 1) { receiver.onNotificationPosted(live) }
            arrayOf(live)
        }

        NotificationReceiver.onPowerChanged(true)
        runCurrent()
        assertEquals("200 m", NavigationState.state.value.distance)
        NotificationReceiver.onPowerChanged(false)
        runCurrent()
        assertEquals(1, reads)
        assertFalse(NavigationState.state.value.active)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun disconnectCancelsOverflowRetry() = runTest {
        val live = mapsNotification(id = 1, title = "200 m", text = "Gira a la izquierda")
        var reads = 0
        val receiver = createConnectedReceiver()
        receiver.snapshotDispatcher = StandardTestDispatcher(testScheduler)
        receiver.snapshotRead = { read -> if (reads == 0) read() else awaitCancellation() }
        NotificationReceiver.onPowerChanged(false)
        receiver.activeNotificationsProvider = {
            reads++
            repeat(NAVIGATION_RESYNC_MAX_EVENTS + 1) { receiver.onNotificationPosted(live) }
            arrayOf(live)
        }

        NotificationReceiver.onPowerChanged(true)
        runCurrent()
        assertEquals("200 m", NavigationState.state.value.distance)
        receiver.onListenerDisconnected()
        runCurrent()
        assertEquals(1, reads)
        assertFalse(NavigationState.state.value.active)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun sleepCancelsInFlightRetryAndAllowsNextWake() = runTest {
        val live = mapsNotification(id = 1, title = "200 m", text = "Gira a la izquierda")
        var retryStarted = false
        val receiver = createConnectedReceiver()
        receiver.snapshotDispatcher = StandardTestDispatcher(testScheduler)
        var first = true
        receiver.snapshotRead = { read ->
            if (first) {
                first = false
                read()
            } else {
                retryStarted = true
                awaitCancellation()
            }
        }
        NotificationReceiver.onPowerChanged(false)
        receiver.activeNotificationsProvider = {
            receiver.activeNotificationsProvider = { arrayOf(live) }
            repeat(NAVIGATION_RESYNC_MAX_EVENTS + 1) { receiver.onNotificationPosted(live) }
            arrayOf(live)
        }

        NotificationReceiver.onPowerChanged(true)
        runCurrent()
        assertTrue(retryStarted)
        NotificationReceiver.onPowerChanged(false)
        runCurrent()
        assertFalse(NavigationState.state.value.active)
        receiver.snapshotRead = { it() }
        NotificationReceiver.onPowerChanged(true)
        runCurrent()
        assertEquals("200 m", NavigationState.state.value.distance)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun failedRecoveryRetriesWithBackoffAndRestoresOtherCandidates() = runTest {
        val live = mapsNotification(id = 1, title = "200 m", text = "Gira a la izquierda")
        val fallback = mapsNotification(id = 2, title = "800 m", text = "Sigue recto")
        val receiver = createConnectedReceiver()
        receiver.snapshotDispatcher = StandardTestDispatcher(testScheduler)
        var attempts = 0
        receiver.snapshotRead = { read -> if (attempts++ in 1..2) null else read() }
        NotificationReceiver.onPowerChanged(false)
        receiver.activeNotificationsProvider = {
            receiver.activeNotificationsProvider = { arrayOf(fallback, live) }
            repeat(NAVIGATION_RESYNC_MAX_EVENTS + 1) { receiver.onNotificationPosted(live) }
            arrayOf(fallback)
        }

        NotificationReceiver.onPowerChanged(true)
        runCurrent()
        assertEquals(2, attempts)
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(3, attempts)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(4, attempts)
        receiver.onNotificationRemoved(live)
        assertEquals("800 m", NavigationState.state.value.distance)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun sleepCancelsRecoveryBackoff() = runTest {
        val live = mapsNotification(id = 1, title = "200 m", text = "Gira a la izquierda")
        val receiver = createConnectedReceiver()
        receiver.snapshotDispatcher = StandardTestDispatcher(testScheduler)
        var attempts = 0
        receiver.snapshotRead = { read -> if (attempts++ == 0) read() else null }
        NotificationReceiver.onPowerChanged(false)
        receiver.activeNotificationsProvider = {
            repeat(NAVIGATION_RESYNC_MAX_EVENTS + 1) { receiver.onNotificationPosted(live) }
            arrayOf(live)
        }

        NotificationReceiver.onPowerChanged(true)
        runCurrent()
        NotificationReceiver.onPowerChanged(false)
        advanceTimeBy(10_000)
        runCurrent()
        assertEquals(2, attempts)
        assertFalse(NavigationState.state.value.active)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun recoveryStopsAfterThreeRetries() = runTest {
        val live = mapsNotification(id = 1, title = "200 m", text = "Gira a la izquierda")
        val receiver = createConnectedReceiver()
        receiver.snapshotDispatcher = StandardTestDispatcher(testScheduler)
        var attempts = 0
        receiver.snapshotRead = { read -> if (attempts++ == 0) read() else null }
        NotificationReceiver.onPowerChanged(false)
        receiver.activeNotificationsProvider = {
            repeat(NAVIGATION_RESYNC_MAX_EVENTS + 1) { receiver.onNotificationPosted(live) }
            arrayOf(live)
        }

        NotificationReceiver.onPowerChanged(true)
        advanceUntilIdle()
        assertEquals(4, attempts)
        assertFalse(NotificationReceiver.notificationSnapshot().inventoryReady)
        assertEquals("200 m", NavigationState.state.value.distance)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun newWakeDuringBackoffStartsFreshRecoveryAndCancelsOldRetry() = runTest {
        val live = mapsNotification(id = 1, title = "200 m", text = "Gira a la izquierda")
        val fallback = mapsNotification(id = 2, title = "800 m", text = "Sigue recto")
        val receiver = createConnectedReceiver()
        receiver.snapshotDispatcher = StandardTestDispatcher(testScheduler)
        var attempts = 0
        receiver.activeNotificationsProvider = {
            when (++attempts) {
                1, 2, 3 -> null
                4 -> {
                    repeat(NAVIGATION_RESYNC_MAX_EVENTS + 1) { receiver.onNotificationPosted(live) }
                    arrayOf(fallback)
                }
                else -> arrayOf(fallback, live)
            }
        }
        NotificationReceiver.onPowerChanged(false)
        NotificationReceiver.onPowerChanged(true)
        advanceTimeBy(1_001)
        assertEquals(3, attempts)
        NotificationReceiver.onPowerChanged(true)
        runCurrent()
        assertEquals(5, attempts)
        receiver.onNotificationRemoved(live)
        assertEquals("800 m", NavigationState.state.value.distance)
        advanceUntilIdle()
        assertEquals(5, attempts)
    }

    @Test
    fun connectionWakeAndRetryReadOffMainThread() {
        val connected = CountDownLatch(1)
        val awakened = CountDownLatch(2)
        val onMainThread = AtomicBoolean(false)
        val receiver = Robolectric.setupService(NotificationReceiver::class.java)
        activeReceiver = receiver
        receiver.activeNotificationsProvider = {
            if (Thread.currentThread() === Looper.getMainLooper().thread) onMainThread.set(true)
            connected.countDown()
            emptyArray()
        }
        receiver.onListenerConnected()
        assertTrue(connected.await(5, TimeUnit.SECONDS))
        NotificationReceiver.onPowerChanged(false)
        receiver.activeNotificationsProvider = {
            if (Thread.currentThread() === Looper.getMainLooper().thread) onMainThread.set(true)
            awakened.countDown()
            if (awakened.count > 0) null else emptyArray()
        }
        NotificationReceiver.onPowerChanged(true)
        assertTrue(awakened.await(5, TimeUnit.SECONDS))
        assertFalse(onMainThread.get())
    }

    @Test
    fun unrelatedRemovalsDoNotOverflowResync() {
        val active = mapsNotification(id = 1, title = "500 m", text = "Gira a la derecha")
        val unrelated = mapsNotification(id = 2, title = "800 m", text = "Sigue recto", pkg = "other.app")
        val receiver = createConnectedReceiver()
        var reads = 0
        NotificationReceiver.onPowerChanged(false)
        receiver.activeNotificationsProvider = {
            reads++
            repeat(NAVIGATION_RESYNC_MAX_EVENTS + 1) { receiver.onNotificationRemoved(unrelated) }
            arrayOf(active)
        }

        NotificationReceiver.onPowerChanged(true)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, reads)
        assertEquals("500 m", NavigationState.state.value.distance)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun failedResyncReadDoesNotWedgeSubsequentResyncs() = runTest {
        val active = mapsNotification(id = 1, title = "300 m", text = "Gira a la izquierda")
        val receiver = createConnectedReceiver()
        receiver.snapshotDispatcher = StandardTestDispatcher(testScheduler)
        var attempts = 0
        NotificationReceiver.onPowerChanged(false)
        receiver.activeNotificationsProvider = {
            attempts++
            if (attempts <= 4) throw IllegalStateException("transient binder failure")
            arrayOf(active)
        }

        NotificationReceiver.onPowerChanged(true)
        advanceUntilIdle()
        assertEquals(4, attempts)
        assertFalse(NotificationReceiver.notificationSnapshot().inventoryReady)

        NotificationReceiver.onPowerChanged(true)
        // Wake again after sleep or screen-on so a new resync runs cleanly.
        screenOn()
        runCurrent()
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        assertEquals(5, attempts)
        assertEquals("300 m", NavigationState.state.value.distance)
        assertTrue(NotificationReceiver.notificationSnapshot().inventoryReady)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun malformedGraceWindowSurvivesScreenOnResyncAndWakeRestoresInventory() = runTest {
        val valid = mapsNotification(id = 1, title = "300 m", text = "Sigue recto")
        val malformed = mapsNotification(id = 1, title = null, text = "Sigue recto")
        val receiver = createConnectedReceiver { arrayOf(valid) }.also {
            it.snapshotDispatcher = UnconfinedTestDispatcher(testScheduler)
        }
        assertTrue(NavigationState.state.value.active)
        receiver.onNotificationPosted(malformed)
        assertTrue(NavigationState.state.value.active)

        receiver.activeNotificationsProvider = { arrayOf(malformed) }
        screenOn()
        advanceUntilIdle()
        assertTrue("Active malformed grace window must survive screen-on resync", NavigationState.state.value.active)

        NotificationReceiver.onPowerChanged(false)
        assertFalse(NotificationReceiver.notificationSnapshot().inventoryReady)
        receiver.activeNotificationsProvider = { arrayOf(valid) }
        NotificationReceiver.onPowerChanged(true)
        advanceUntilIdle()
        assertTrue("Wake must restore inventoryReady even if grace expiry is reconciled", NotificationReceiver.notificationSnapshot().inventoryReady)
    }

    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun reconnectDiscardsQueuedReadAndRetriesNullBeforePublishingEmptyInventory() = runTest {
        val receiver = createConnectedReceiver()
        receiver.snapshotDispatcher = StandardTestDispatcher(testScheduler)
        var reads = 0
        receiver.activeNotificationsProvider = { if (++reads == 1) null else emptyArray() }
        receiver.onListenerConnected()
        receiver.onListenerConnected()
        assertFalse(NotificationReceiver.notificationSnapshot().inventoryReady)
        runCurrent()
        assertEquals(2, reads)
        assertTrue(NotificationReceiver.notificationSnapshot().inventoryReady)
        assertTrue(NotificationReceiver.notificationSnapshot().activePackages.isEmpty())
    }

    private fun screenOn() {
        RuntimeEnvironment.getApplication().sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    private fun mapsNotification(
        id: Int, title: String?, text: String, pkg: String = NavigationNotificationRouter.MAPS_PACKAGE
    ): StatusBarNotification {
        val notification = Notification().apply {
            flags = Notification.FLAG_ONGOING_EVENT
            extras = Bundle().apply {
                putString(Notification.EXTRA_TITLE, title)
                putString(Notification.EXTRA_TEXT, text)
            }
        }
        return StatusBarNotification(
            pkg,
            pkg,
            id,
            null,
            Process.myUid(),
            Process.myPid(),
            0,
            notification,
            Process.myUserHandle(),
            System.currentTimeMillis()
        )
    }
}
