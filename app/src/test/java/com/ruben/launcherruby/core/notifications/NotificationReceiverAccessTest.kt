package com.ruben.launcherruby.core.notifications

import android.app.Application
import android.provider.Settings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class NotificationReceiverAccessTest {

    @Test fun isAccessGranted_readsSettingsSecureForCurrentComponent() {
        val context = RuntimeEnvironment.getApplication()
        val component = "${context.packageName}/${NotificationReceiver::class.java.name}"

        Settings.Secure.putString(context.contentResolver, "enabled_notification_listeners", null)
        assertFalse(NotificationReceiver.isAccessGranted(context))

        Settings.Secure.putString(
            context.contentResolver,
            "enabled_notification_listeners",
            "${context.packageName}/com.ruben.launcherruby.core.common.NotificationReceiver"
        )
        assertFalse(NotificationReceiver.isAccessGranted(context))

        Settings.Secure.putString(context.contentResolver, "enabled_notification_listeners", component)
        assertTrue(NotificationReceiver.isAccessGranted(context))
    }
}
