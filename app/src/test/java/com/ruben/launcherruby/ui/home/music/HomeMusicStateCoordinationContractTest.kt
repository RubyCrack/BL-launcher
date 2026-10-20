package com.ruben.launcherruby.ui.home.music

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicStateCoordinationContractTest {

    private val activity = File(
        "src/main/java/com/ruben/launcherruby/ui/home/startup/HomeStartupTasks.kt"
    ).readText()

    private val media = File(
        "src/main/java/com/ruben/launcherruby/ui/home/music/HomeMediaCoordinator.kt"
    ).readText()

    @Test
    fun activityDelegatesMusicStateAndReadsCoordinatorSnapshot() {
        assertTrue(activity.contains("mediaCoordinator.onMusicStateChanged(activity.dashboardCoordinator.musicManager.state.value)"))
        assertTrue(media.contains("val musicStateCoordinator: HomeMusicStateCoordinator"))
        assertTrue(media.contains("musicStateCoordinator.onMusicStateChanged("))
        assertTrue(media.contains("musicStateCoordinator.currentState"))
        assertTrue(media.contains("musicStateCoordinator.lastTimestampMs"))
        assertFalse(activity.contains("private var ultimoEstado:"))
        assertFalse(activity.contains("private var ultimoTimestamp"))
    }

    @Test
    fun coordinatorWiringDefersLazyControllerAccess() {
        val wiring = media
            .substringAfter("val musicStateCoordinator: HomeMusicStateCoordinator")
            .substringBefore("val spotifyLibraryModel:")
        assertTrue(wiring.contains("HomeMusicStateCoordinator.Output("))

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
