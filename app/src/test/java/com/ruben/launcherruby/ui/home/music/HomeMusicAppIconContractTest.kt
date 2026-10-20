package com.ruben.launcherruby.ui.home.music

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicAppIconContractTest {
    private val activity = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
    ).readText()

    private val media = File("src/main/java/com/ruben/launcherruby/ui/home/music/HomeMediaCoordinator.kt").readText()

    @Test
    fun activityDelegatesAppIconAndLifecycleOwnership() {
        assertTrue(activity.contains("refreshMusicIconTheme = mediaCoordinator::refreshIconTheme"))
        assertTrue(activity.contains("mediaCoordinator.releasePlaybackUi()"))
        assertTrue(media.contains("HomeMusicAppIconController("))
        assertTrue(media.contains("updateAppIcon = { musicAppIconController.render(it.paqueteApp) }"))
        assertTrue(media.contains("val icon = musicAppIconControllerRef"))
        assertTrue(media.contains("icon?.onDestroy()"))
        assertFalse(activity.contains("private var iconJob"))
        assertFalse(activity.contains("private fun actualizarIconoApp("))
        assertFalse(activity.contains("AppIconCache["))
        assertFalse(activity.contains("AppIconCache.load("))
    }
}
