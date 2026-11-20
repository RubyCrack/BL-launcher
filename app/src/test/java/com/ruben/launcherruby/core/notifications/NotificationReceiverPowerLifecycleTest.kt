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
    fun powerOnAndScreenOnResyncActiveNavigationNotificationsSafely() {
        val active = mapsNotification(id = 2, title = "500 m", text = "Gira a la derecha en Calle Mayor")
        var currentNotifications: Array<StatusBarNotification> = arrayOf(active)
        val receiver = createConnectedReceiver { currentNotifications }
        assertTrue(NavigationState.state.value.active)
        assertEquals(NavigationState.Maneuver.TURN_RIGHT, NavigationState.state.value.maneuver)

        NotificationReceiver.onPowerChanged(false)
        assertFalse(NavigationState.state.value.active)

        // Power wake restores still-active guidance from activeNotifications.
        NotificationReceiver.onPowerChanged(true)
        assertTrue(NavigationState.state.value.active)
        assertEquals("500 m", NavigationState.state.value.distance)

        // If SecurityException occurs reading activeNotifications, wake resync does not crash.
        val receiverWithSecurityFailure = createConnectedReceiver { throw SecurityException("not bound") }
        NavigationState.publish(
            NavigationState.State(
                active = true,
                maneuver = NavigationState.Maneuver.TURN_LEFT,
                distance = "100 m",
                instruction = "Calle Sol"
            )
        )
        NotificationReceiver.onPowerChanged(true)
        assertTrue(NavigationState.state.value.active)

        // Screen-on also resyncs when no expiry is pending (e.g. notification dismissed during sleep).
        currentNotifications = emptyArray()
        receiverWithSecurityFailure.activeNotificationsProvider = { currentNotifications }
        RuntimeEnvironment.getApplication().sendBroadcast(Intent(Intent.ACTION_SCREEN_ON))
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertFalse(NavigationState.state.value.active)
    }

    private fun createConnectedReceiver(
        provider: () -> Array<StatusBarNotification>? = { emptyArray() }
    ): NotificationReceiver {
        activeReceiver?.onDestroy()
        val receiver = Robolectric.setupService(NotificationReceiver::class.java)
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
