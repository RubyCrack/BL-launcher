package com.ruben.launcherruby.hardware.apps

import android.app.Application
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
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
    private fun contextWith(pm: PackageManager) = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        override fun getPackageManager() = pm
    }

    @Test fun canShortcutsRequireTheExportedRouterEvenWhenThePackageHasALauncher() {
        val pkg = "com.can.activity"
        val router = ComponentName(pkg, "com.can.ui.CanActivity")
        val pm = mockk<PackageManager>()
        every { pm.getActivityInfo(any(), 0) } throws PackageManager.NameNotFoundException()
        every { pm.getLaunchIntentForPackage(any()) } returns null
        every { pm.getLaunchIntentForPackage(pkg) } returns Intent().setClassName(pkg, "other.Main")
        val context = contextWith(pm)
        val generic = JancarAppCatalog.availableRadioSettings(context).filter { it.packageName == pkg }
        assertEquals(listOf("Información del vehículo"), generic.map { it.label })
        assertEquals("other.Main", JancarAppCatalog.createLaunchIntent(context, generic.single())?.component?.className)

        every { pm.getActivityInfo(router, 0) } returns ActivityInfo().apply { exported = true }
        val shortcuts = JancarAppCatalog.availableRadioSettings(context).filter { it.dataUri != null }
        assertEquals(listOf("MileageInfo", "AutoSetting"), shortcuts.map { entry ->
            val intent = requireNotNull(JancarAppCatalog.createLaunchIntent(context, entry))
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals(router, intent.component)
            intent.data?.getQueryParameter("type")
        })
        every { pm.getActivityInfo(router, 0) } returns ActivityInfo().apply { exported = false }
        assertEquals(null, JancarAppCatalog.createLaunchIntent(context, shortcuts.first()))
        assertFalse(JancarAppCatalog.launch(context, shortcuts.first()))
    }

    @Test fun failingPackageLookupCannotBlockTheRestOfTheDrawerOrCrashALaunch() {
        val pm = mockk<PackageManager>()
        every { pm.getActivityInfo(any(), 0) } throws PackageManager.NameNotFoundException()
        every { pm.getLaunchIntentForPackage(any()) } returns null
        every { pm.getLaunchIntentForPackage("com.jancar.radio") } throws SecurityException("blocked")
        every { pm.getLaunchIntentForPackage("com.jancar.radio_v2") } returns
            Intent().setClassName("com.jancar.radio_v2", "radio.Main")
        val context = contextWith(pm)
        assertFalse(JancarAppCatalog.launch(context, "com.jancar.radio"))
        assertEquals("radio.Main", JancarAppCatalog.getHiddenJancarApps(context).single().activityName)
    }

    @Test fun absentOemPackagesAreResolvedOncePerScanAndRetriedNextTime() {
        val pm = mockk<PackageManager>()
        every { pm.getActivityInfo(any(), 0) } throws PackageManager.NameNotFoundException()
        every { pm.getLaunchIntentForPackage(any()) } returns null
        val context = contextWith(pm)
        assertTrue(JancarAppCatalog.getHiddenJancarApps(context).isEmpty())
        verify(exactly = 1) { pm.getLaunchIntentForPackage("com.jancar.settings") }
        verify(exactly = 1) { pm.getLaunchIntentForPackage("com.jancar.music") }
        every { pm.getLaunchIntentForPackage("com.jancar.settings") } returns
            Intent().setClassName("com.jancar.settings", "settings.Main")
        assertTrue(JancarAppCatalog.getHiddenJancarApps(context).any { it.activityName == "settings.Main" })
        verify(exactly = 2) { pm.getLaunchIntentForPackage("com.jancar.settings") }
    }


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
