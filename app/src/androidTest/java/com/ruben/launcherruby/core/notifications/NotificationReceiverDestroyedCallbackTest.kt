package com.ruben.launcherruby.core.notifications

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Process
import android.os.UserHandle
import android.service.notification.StatusBarNotification
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.features.maps.navigation.NavigationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NotificationReceiverDestroyedCallbackTest {
    @Test fun destroyReleasesAnActuallyQueuedExpiryAndRegisteredReceiver() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val state = listenerState()
            val receiver = receiver(state.connect(emptyMap()))
            try {
                receiver.onNotificationPosted(notification(1, "200 m", "Gira a la izquierda"))
                assertTrue(NavigationState.state.value.active)
                receiver.onNotificationPosted(notification(1, null, "Gira a la izquierda"))
                receiver.javaClass.getDeclaredMethod("registerScreenOnReceiver").apply { isAccessible = true }.invoke(receiver)
                val handler = field(receiver, "navigationExpiryHandler") as Handler
                assertTrue(handler.hasMessages(0))
                assertTrue(field(receiver, "screenOnReceiverRegistered") as Boolean)

                receiver.onDestroy()

                assertFalse(handler.hasMessages(0))
                assertFalse(field(receiver, "screenOnReceiverRegistered") as Boolean)
                assertThrows(IllegalArgumentException::class.java) {
                    InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
                        .unregisterReceiver(field(receiver, "screenOnReceiver") as BroadcastReceiver)
                }
                assertNull(field(receiver, "listenerLease"))
                assertNull(field(receiver, "pendingNavigationExpiryAtMs"))
                assertFalse(state.snapshot().connected)
                assertTrue(state.snapshot().activePackages.isEmpty())
                assertFalse(NavigationState.state.value.active)
            } finally { receiver.onDestroy() }
        }
    }

    @Test fun staleServiceAndItsRetainedCallbacksCannotClearTheReplacementOwner() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val state = listenerState()
            val old = receiver(state.connect(emptyMap()))
            var replacement: NotificationReceiver? = null
            try {
                old.onNotificationPosted(notification(1, "200 m", "Gira a la izquierda"))
                old.onNotificationPosted(notification(1, null, "Gira a la izquierda"))
                val expiry = field(old, "navigationExpiryCallback") as Runnable
                val screen = field(old, "screenOnReceiver") as BroadcastReceiver
                replacement = receiver(state.connect(emptyMap()))
                replacement.onNotificationPosted(notification(2, "300 m", "Gira a la derecha"))
                val expected = NavigationState.state.value
                assertTrue(expected.active)

                old.onDestroy()
                expiry.run()
                screen.onReceive(InstrumentationRegistry.getInstrumentation().targetContext, Intent(Intent.ACTION_SCREEN_ON))
                old.onNotificationPosted(notification(1, "400 m", "Gira a la izquierda"))
                old.onNotificationRemoved(notification(2, null, ""))

                assertEquals(expected, NavigationState.state.value)
                assertTrue(state.snapshot().connected)
                assertFalse((field(old, "navigationExpiryHandler") as Handler).hasMessages(0))
            } finally {
                old.onDestroy()
                replacement?.onDestroy()
            }
        }
    }

    @Test fun lateConnectionCannotReviveADestroyedService() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val receiver = NotificationReceiver()
            receiver.onDestroy()
            // A destroyed instance must return before touching its old Context or Binder wrapper.
            receiver.onListenerConnected()
            assertNull(field(receiver, "listenerLease"))
            assertFalse(field(receiver, "screenOnReceiverRegistered") as Boolean)
            assertNull(field(receiver, "pendingNavigationExpiryAtMs"))
            receiver.onListenerDisconnected()
            receiver.onDestroy()
        }
    }

    private fun field(receiver: NotificationReceiver, name: String): Any? =
        receiver.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(receiver)

    private fun listenerState(): NotificationListenerState = NotificationReceiver::class.java
        .getDeclaredField("listenerState").apply { isAccessible = true }.get(null) as NotificationListenerState

    private fun receiver(lease: NotificationListenerLease): NotificationReceiver = NotificationReceiver().apply {
        ContextWrapper::class.java.getDeclaredField("mBase").apply { isAccessible = true }
            .set(this, InstrumentationRegistry.getInstrumentation().targetContext.applicationContext)
        javaClass.getDeclaredField("listenerLease").apply { isAccessible = true }.set(this, lease)
    }

    private fun notification(id: Int, title: String?, text: String): StatusBarNotification {
        val notification = Notification().apply {
            flags = Notification.FLAG_ONGOING_EVENT
            extras = Bundle().apply {
                putString(Notification.EXTRA_TITLE, title)
                putString(Notification.EXTRA_TEXT, text)
            }
        }
        val pkg = "com.google.android.apps.maps"
        return StatusBarNotification(pkg, pkg, id, null, Process.myUid(), Process.myPid(), 0, notification,
            UserHandle.getUserHandleForUid(Process.myUid()), System.currentTimeMillis())
    }
}
