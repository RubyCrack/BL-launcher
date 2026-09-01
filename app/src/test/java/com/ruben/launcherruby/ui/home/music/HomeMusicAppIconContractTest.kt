package com.ruben.launcherruby.ui.home.music

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicAppIconContractTest {
    private val activity = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
    ).readText()

    @Test
    fun activityDelegatesAppIconAndLifecycleOwnership() {
        assertTrue(activity.contains("HomeMusicAppIconController("))
        assertTrue(activity.contains("updateAppIcon = { musicAppIconController.render(it.paqueteApp) }"))
        assertTrue(activity.contains("musicAppIconController.onDestroy()"))
        assertFalse(activity.contains("private var iconJob"))
        assertFalse(activity.contains("private fun actualizarIconoApp("))
        assertFalse(activity.contains("AppIconCache["))
        assertFalse(activity.contains("AppIconCache.load("))
    }
}
