package com.ruben.launcherruby.hardware.apps

import android.app.Application
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class JancarAppCatalogTest {

    @Test
    fun createLaunchIntentResolvesLaterFrequentAppsEntryWhenFirstEntryIsNotExported() {
        val context = RuntimeEnvironment.getApplication()
        val pm = shadowOf(context.packageManager)
        val pkg = "com.jancar.music"
        val secondEntryActivity = "com.jancar.music.activity.LocalMusicActivity"
        pm.installPackage(
            PackageInfo().apply {
                packageName = pkg
                applicationInfo = ApplicationInfo().apply { packageName = pkg }
                activities = arrayOf(
                    ActivityInfo().apply {
                        packageName = pkg
                        name = secondEntryActivity
                        exported = true
                        applicationInfo = ApplicationInfo().apply { packageName = pkg }
                    }
                )
            }
        )

        val intent = JancarAppCatalog.createLaunchIntent(context, pkg)

        assertNotNull(intent)
        assertEquals(secondEntryActivity, intent!!.component?.className)
    }

    @Test
    fun createLaunchIntentDoesNotHijackAndroidSettingsViaRadioSettings() {
        val context = RuntimeEnvironment.getApplication()
        val pm = shadowOf(context.packageManager)
        val pkg = "com.android.settings"
        val launcherActivity = "com.android.settings.Settings"
        val deviceInfoActivity = "com.android.settings.Settings\$DeviceInfoSettingsActivity"
        pm.installPackage(
            PackageInfo().apply {
                packageName = pkg
                applicationInfo = ApplicationInfo().apply { packageName = pkg }
                activities = arrayOf(
                    ActivityInfo().apply {
                        packageName = pkg
                        name = deviceInfoActivity
                        exported = true
                        applicationInfo = ApplicationInfo().apply { packageName = pkg }
                    },
                    ActivityInfo().apply {
                        packageName = pkg
                        name = launcherActivity
                        exported = true
                        applicationInfo = ApplicationInfo().apply { packageName = pkg }
                    }
                )
            }
        )
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg)
        pm.addResolveInfoForIntent(
            launcherIntent,
            ResolveInfo().apply {
                activityInfo = ActivityInfo().apply {
                    packageName = pkg
                    name = launcherActivity
                    exported = true
                    applicationInfo = ApplicationInfo().apply { packageName = pkg }
                }
            }
        )

        val intent = JancarAppCatalog.createLaunchIntent(context, pkg)

        assertNotNull(intent)
        assertEquals(launcherActivity, intent!!.component?.className)
    }

    @Test
    fun launchAddsNewTaskFlagForNonActivityContextAndReturnsFalseWhenMissing() {
        val context = RuntimeEnvironment.getApplication()
        val pm = shadowOf(context.packageManager)
        val entry = JancarAppCatalog.radioSettings.first()
        pm.installPackage(
            PackageInfo().apply {
                packageName = entry.packageName
                applicationInfo = ApplicationInfo().apply { packageName = entry.packageName }
                activities = arrayOf(
                    ActivityInfo().apply {
                        packageName = entry.packageName
                        name = entry.activityNames.first()
                        exported = true
                        applicationInfo = ApplicationInfo().apply { packageName = entry.packageName }
                    }
                )
            }
        )

        assertTrue(JancarAppCatalog.launch(context, entry))
        val launched = shadowOf(context).nextStartedActivity
        assertNotNull(launched)
        assertTrue((launched.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
        assertFalse(JancarAppCatalog.launch(context, "missing.pkg"))
    }
}
