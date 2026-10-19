package com.ruben.launcherruby.hardware.apps

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.models.AppInfo
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppPackageOptionsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun packageSelectionNamesTheResolvedActivityInsteadOfTheFirstAlphabeticalTile() {
        val component = requireNotNull(JancarAppCatalog.createLaunchIntent(context, context.packageName)?.component)
        val other = AppInfo("A different screen", component.packageName, "some.other.Activity")
        val actual = AppInfo("Z actual destination", component.packageName, component.className)

        assertEquals(listOf(actual.label to actual.packageName),
            AppRegistryManager.packageOptions(context, listOf(other, actual)))
    }

    @Test fun unlistedLaunchActivityUsesItsOwnLabelAndMissingPackagesAreOmitted() {
        val component = requireNotNull(JancarAppCatalog.createLaunchIntent(context, context.packageName)?.component)
        val expectedLabel = context.packageManager.getActivityInfo(component, 0)
            .loadLabel(context.packageManager).toString()
        val entries = listOf(
            AppInfo("Wrong screen", component.packageName, "some.other.Activity"),
            AppInfo("Missing", "missing.package", "missing.Activity")
        )

        assertEquals(listOf(expectedLabel to component.packageName),
            AppRegistryManager.packageOptions(context, entries))
    }
}
