package com.ruben.launcherruby.features.music

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicMetadataPublicationContractTest {
    @Test fun metadataEventsReachTheBoundedPublicationWindowWithoutWaitingForSilence() {
        val source = File("src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt").readText()
        val callback = source.substringAfter("onMetadataChanged = { controller ->")
            .substringBefore("onPlaybackChanged =")
        assertTrue("Continuous metadata must enter the existing coalescer", callback.contains("requestUpdate()"))
        assertFalse("A resettable delay can starve continuous metadata", source.contains("metaDebounceJob"))
    }
}
