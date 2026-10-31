package com.ruben.launcherruby.features.music

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicManagerNextTrackContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt"
    ).readText()

    @Test
    fun managerPublishesNextTrackInTheCurrentState() {
        assertTrue(source.contains("val nextTrack: NextTrack? = null"))
        assertTrue(source.contains("nextTrack = nextTrack"))
        assertTrue(source.contains("onQueueChanged = { nextTrackPublicationCache.clear(); requestUpdate() }"))
    }

    @Test
    fun managerMapsPlatformQueueAndActiveItemIntoResolver() {
        val publisher = source.substringAfter("private fun resolveNextTrack")
            .substringBefore("private fun intentarAutoResume")

        assertTrue(publisher.contains("activeQueueItemId"))
        assertTrue(publisher.contains("controller.queue"))
        assertTrue(publisher.contains("QueueTrack("))
        assertTrue(publisher.contains("nextTrackPublicationCache.resolve("))
        assertTrue(publisher.indexOf("nextTrackPublicationCache.resolve(") < publisher.indexOf("controller.queue"))
        assertTrue(publisher.contains("sessionToken = controller.sessionToken"))
        assertTrue(source.contains("resolveNextTrack(ctrl, meta, playbackState)"))
    }

    @Test
    fun nextTrackIsClearedForSessionChangesRadioAndRelease() {
        val sessionChange = source.substringAfter("private fun onSessionControllerChanged")
            .substringBefore("private fun resolveNextTrack")
        val release = source.substringAfter("fun liberar()")
            .substringBefore("fun togglePlayPause")

        assertTrue(sessionChange.contains("nextTrackPublicationCache.clear()"))
        assertTrue(source.contains("if (esRadioActiva())"))
        assertTrue(release.contains("nextTrackPublicationCache.clear()"))
    }
}
