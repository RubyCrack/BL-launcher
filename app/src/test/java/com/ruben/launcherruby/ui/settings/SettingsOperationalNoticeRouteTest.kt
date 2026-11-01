package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import android.provider.Settings
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SettingsOperationalNoticeRouteTest {
    @Test fun missingPermissionOpensAppDetailsAndRecoversWhenOemRejectsIt() {
        Robolectric.buildActivity(PermissionSettingsRouteRegressionTest.Host::class.java).setup().use { fixture ->
            val host = fixture.get()
            val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${host.packageName}"))
            for (intent in listOf(details, Intent(Settings.ACTION_SETTINGS))) {
                shadowOf(host.packageManager).addResolveInfoForIntent(intent, ResolveInfo().apply {
                    activityInfo = ActivityInfo().apply { name = "Settings"; packageName = "com.android.settings"; exported = true }
                })
            }
            val controller = SettingsOperationalNoticesController(host, ProfilePrefsManager(host))
            val resolve = controller.javaClass.getDeclaredMethod("actionIntent", SettingsOperationalNotice.Action::class.java)
                .apply { isAccessible = true }
            val open = controller.javaClass.getDeclaredMethod("openAction", Intent::class.java)
                .apply { isAccessible = true }
            val intent = resolve.invoke(controller, SettingsOperationalNotice.Action.OPEN_APP_PERMISSIONS) as Intent
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
            assertEquals("package:${host.packageName}", intent.data.toString())
            open.invoke(controller, intent)
            assertEquals(listOf(Settings.ACTION_APPLICATION_DETAILS_SETTINGS), host.attempts)
            host.attempts.clear()
            host.blockedAction = Settings.ACTION_APPLICATION_DETAILS_SETTINGS
            open.invoke(controller, intent)
            assertEquals(listOf(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Settings.ACTION_SETTINGS), host.attempts)
            host.attempts.clear()
            host.rejectAll = true
            open.invoke(controller, intent)
            assertEquals(listOf(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Settings.ACTION_SETTINGS), host.attempts)
        }
    }
}
