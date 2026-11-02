package com.ruben.launcherruby.core.updater

import android.app.Application
import android.app.Notification
import com.ruben.launcherruby.ui.activities.SettingsActivity
import com.ruben.launcherruby.ui.settings.SettingsNavigationPolicy
import com.ruben.launcherruby.ui.settings.SettingsSection
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class OtaNotificationRouteTest {
    @Test fun notificationUsesTheExistingUpdateRoute() {
        val owner = Robolectric.buildService(OtaDownloadService::class.java).create()
        try {
            val notification = OtaUpdateNotifications.download(owner.get(), 50)
            val intent = shadowOf(notification.contentIntent).savedIntent
            assertEquals(SettingsActivity::class.java.name, intent.component!!.className)
            val route = SettingsNavigationPolicy.restore(intent.getStringExtra("settings_section"), intent.getStringExtra("settings_tab"))
            assertEquals(SettingsSection.SYSTEM, route.section)
            assertEquals("update", route.tab)
        } finally { owner.destroy() }
    }
}
