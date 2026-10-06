package com.ruben.launcherruby.core.notifications

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NotificationReceiverDestroyedCallbackTest {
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
}
