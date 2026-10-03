package com.ruben.launcherruby.features.music

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicManagerNextTrackContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt"
    ).readText()

    @Test
    fun managerPublishesNextTrackInASeparateStateFlow() {
        assertTrue(source.contains("private val _nextTrack = MutableStateFlow<NextTrack?>(null)"))
        assertTrue(source.contains("val nextTrack: StateFlow<NextTrack?> = _nextTrack.asStateFlow()"))
        assertTrue(source.contains("onQueueChanged = { controller -> publishNextTrack(controller, queueChanged = true) }"))
    }

    @Test
    fun managerMapsPlatformQueueAndActiveItemIntoResolver() {
        val publisher = source.substringAfter("private fun publishNextTrack")
            .substringBefore("private fun intentarAutoResume")

        assertTrue(publisher.contains("activeQueueItemId"))
        assertTrue(publisher.contains("controller.queue"))
        assertTrue(publisher.contains("QueueTrack("))
        assertTrue(publisher.contains("nextTrackPublicationCache.resolve("))
        assertTrue(publisher.indexOf("nextTrackPublicationCache.resolve(") < publisher.indexOf("controller.queue"))
        assertTrue(publisher.contains("sessionToken = controller.sessionToken"))
        assertTrue(publisher.contains("queueChanged = queueChanged"))
    }

    @Test
    fun nextTrackIsClearedForSessionChangesRadioAndRelease() {
        val sessionChange = source.substringAfter("private fun onSessionControllerChanged")
            .substringBefore("private fun publishNextTrack")
        val release = source.substringAfter("fun liberar()")
            .substringBefore("fun togglePlayPause")

        assertTrue(sessionChange.contains("_nextTrack.value = null"))
        assertTrue(sessionChange.contains("nextTrackPublicationCache.clear()"))
        assertTrue(source.contains("if (esRadioActiva())"))
        assertTrue(release.contains("_nextTrack.value = null"))
        assertTrue(release.contains("nextTrackPublicationCache.clear()"))
    }
}
