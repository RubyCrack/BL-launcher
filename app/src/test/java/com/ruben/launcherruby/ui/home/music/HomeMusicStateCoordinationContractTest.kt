package com.ruben.launcherruby.ui.home.music

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicStateCoordinationContractTest {

    private val activity = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
    ).readText()

    @Test
    fun activityDelegatesMusicStateAndReadsCoordinatorSnapshot() {
        assertTrue(activity.contains("private val musicStateCoordinator by lazy"))
        assertTrue(activity.contains("musicStateCoordinator.onMusicStateChanged("))
        assertTrue(activity.contains("musicStateCoordinator.currentState"))
        assertTrue(activity.contains("musicStateCoordinator.lastTimestampMs"))
        assertFalse(activity.contains("private var ultimoEstado:"))
        assertFalse(activity.contains("private var ultimoTimestamp"))
    }

    @Test
    fun coordinatorWiringDefersLazyControllerAccess() {
        val wiring = activity
            .substringAfter("private val musicStateCoordinator by lazy")
            .substringBefore("private var accentViews")

        assertFalse(wiring.contains("radioWaveController::gestionar"))
        assertFalse(wiring.contains("radioWaveController::ocultar"))
        assertFalse(wiring.contains("musicProgressController::actualizarProgreso"))
        assertFalse(wiring.contains("vinylController::onMusicStateChanged"))
    }

    @Test
    fun textAndArtworkRemainOutsideTheCoordinatorContract() {
        val coordinator = File(
            "src/main/java/com/ruben/launcherruby/ui/home/music/HomeMusicStateCoordinator.kt"
        ).readText()
        assertFalse(coordinator.contains("MusicUiState"))
        assertFalse(coordinator.contains("AlbumArt"))
        assertFalse(coordinator.contains("MusicText"))
    }
}
