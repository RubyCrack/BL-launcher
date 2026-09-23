package com.ruben.launcherruby.ui.home.music

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioWavePermissionContractTest {
    @Test
    fun outputMixVisualizerRequestsBothPlatformPermissions() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val permissions = Regex("<uses-permission\\s+android:name=\"([^\"]+)\"")
            .findAll(manifest)
            .map { it.groupValues[1] }
            .toSet()

        assertTrue("RECORD_AUDIO required for Visualizer", "android.permission.RECORD_AUDIO" in permissions)
        assertTrue("Session 0 additionally requires MODIFY_AUDIO_SETTINGS",
            "android.permission.MODIFY_AUDIO_SETTINGS" in permissions)
    }
}
