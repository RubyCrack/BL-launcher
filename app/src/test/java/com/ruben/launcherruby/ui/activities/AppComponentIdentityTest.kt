package com.ruben.launcherruby.ui.activities

import com.ruben.launcherruby.models.AppInfo
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppComponentIdentityTest {

    private val primaryActivity = AppInfo(
        label = "OEM launcher",
        packageName = "com.oem.launcher",
        activityName = "com.oem.launcher.MainActivity"
    )
    private val secondaryActivity = primaryActivity.copy(
        label = "OEM radio",
        activityName = "com.oem.launcher.RadioActivity"
    )

    @Test
    fun `diff callback distinguishes same package different activities`() {
        assertFalse(
            AppInfo.DIFF_CALLBACK.areItemsTheSame(primaryActivity, secondaryActivity)
        )
    }

    @Test
    fun `apps adapter stable ids distinguish same package different activities`() {
        val source = File(
            "src/main/java/com/ruben/launcherruby/ui/adapters/AppsAdapter.kt"
        ).readText()

        assertTrue(source.contains("apps[position].componentStableId()"))
        assertFalse(source.contains("apps[position].packageName.hashCode()"))
    }

    @Test
    fun `component stable ids distinguish activities and pack both hashes`() {
        assertNotEquals(
            primaryActivity.componentStableId(),
            secondaryActivity.componentStableId()
        )
        assertEquals(
            primaryActivity.componentStableId(),
            primaryActivity.copy(label = "Updated label").componentStableId()
        )
        assertEquals(
            (primaryActivity.packageName.hashCode().toLong() shl 32) or
                (primaryActivity.activityName.hashCode().toLong() and 0xFFFFFFFFL),
            primaryActivity.componentStableId()
        )
    }

    @Test
    fun `component stable id source combines package and activity hashes`() {
        val source = File(
            "src/main/java/com/ruben/launcherruby/models/AppInfo.kt"
        ).readText()

        assertTrue(source.contains("fun componentStableId(): Long"))
        assertTrue(source.contains("packageName.hashCode().toLong() shl 32"))
        assertTrue(source.contains("activityName.hashCode().toLong() and 0xFFFFFFFFL"))
    }

    @Test
    fun `apps activity delegates item identity to AppInfo canonical api`() {
        val source = File(
            "src/main/java/com/ruben/launcherruby/ui/activities/AppsActivity.kt"
        ).readText()

        assertTrue(source.contains("AppInfo.DIFF_CALLBACK.areItemsTheSame(old[oldPos], new[newPos])"))
        assertFalse(source.contains("old[oldPos].packageName == new[newPos].packageName"))
    }

    @Test
    fun `icon changes rebind the same component without changing its stable id`() {
        val updated = primaryActivity.copy(iconRevision = 1L)
        assertTrue(AppInfo.DIFF_CALLBACK.areItemsTheSame(primaryActivity, updated))
        assertFalse(AppInfo.DIFF_CALLBACK.areContentsTheSame(primaryActivity, updated))
        assertEquals(primaryActivity.componentStableId(), updated.componentStableId())
    }
}
