package com.ruben.launcherruby

import android.content.ComponentName
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.core.notifications.NotificationReceiver
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.activities.MainActivity
import com.ruben.launcherruby.ui.activities.SettingsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Guards the exported-component contract exercised by the system and other apps. */
@RunWith(AndroidJUnit4::class)
class ManifestComponentContractTest {

    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val packageManager get() = context.packageManager

    @Test fun homeLauncherEntryIsPublicButInternalActivitiesStayPrivate() {
        val launcher = packageManager.getActivityInfo(ComponentName(context, HomeActivity::class.java), 0)
        val main = packageManager.getActivityInfo(ComponentName(context, MainActivity::class.java), 0)
        val settings = packageManager.getActivityInfo(ComponentName(context, SettingsActivity::class.java), 0)

        assertTrue(launcher.exported)
        assertFalse(main.exported)
        assertFalse(settings.exported)
    }

    @Test fun notificationListenerKeepsTheSystemBindingPermission() {
        val service = packageManager.getServiceInfo(ComponentName(context, NotificationReceiver::class.java), 0)

        assertTrue(service.exported)
        assertEquals("android.permission.BIND_NOTIFICATION_LISTENER_SERVICE", service.permission)
    }
}
