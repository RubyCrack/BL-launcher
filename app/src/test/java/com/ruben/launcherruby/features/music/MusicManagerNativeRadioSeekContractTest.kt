package com.ruben.launcherruby.features.music

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicManagerNativeRadioSeekContractTest {
    private val managerSource = File(
        "src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt"
    ).readText()
    private val backendSource = File(
        "src/main/java/com/ruben/launcherruby/features/music/AndroidMusicTransportBackend.kt"
    ).readText()

    @Test
    fun `manager wires every live identity into native radio seek backend`() {
        assertTrue(managerSource.contains("currentLifecycleGeneration = { lifecycleGeneration.get() }"))
        assertTrue(managerSource.contains("currentMediaSource = { JancarMediaSourceClient.source.value }"))
        assertTrue(managerSource.contains("currentSessionToken = { controladorActivo?.sessionToken }"))
        assertTrue(managerSource.contains("currentProfileId = { profilePrefs.activeProfile }"))
    }

    @Test
    fun `backend delegates seek fallback ownership to coordinator`() {
        assertTrue(backendSource.contains("nativeRadioSeekCoordinator.seek(forward, activeController())"))
        assertTrue(backendSource.contains("private val nativeRadioSeekCoordinator"))
        assertTrue(backendSource.contains("postToMain = { callback -> mainHandler.post"))
        assertTrue(backendSource.contains("fallbackToController"))
        assertFalse(backendSource.contains("private fun seekNativeRadioFallback"))
    }
}
