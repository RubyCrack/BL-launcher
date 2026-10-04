package com.ruben.launcherruby.features.music

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicManagerProfileCacheContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt"
    ).readText()

    @Test
    fun `manager delegates cache while keeping invalidation boundaries`() {
        assertTrue(source.contains("sourceProfileResolver.currentProfile("))
        assertTrue(source.contains("sourceProfileResolver.invalidateProfileCache()"))
        assertTrue(source.split("invalidatePerfilCache()").size >= 6)
        assertFalse(source.contains("private var perfilCache"))
        val sessionCallback = source.substringAfter("private fun onSessionControllerChanged")
            .substringBefore("private fun publishNextTrack")
        assertTrue(sessionCallback.contains("invalidatePerfilCache()"))
    }

    @Test
    fun `profile reconciliation reloads preferred package without persisting`() {
        val reconciliation = source.substringAfter("fun synchronizeActiveProfile()")
            .substringBefore("private fun debounceRequestUpdate()")

        assertTrue(source.contains("private val paquetePreferidoCache = MusicPreferredPackageCache("))
        assertTrue(reconciliation.contains("paquetePreferidoCache.reload()"))
        assertTrue(reconciliation.contains("packageMetadataResolver.clear()"))
        assertTrue(reconciliation.contains("invalidatePerfilCache()"))
        assertTrue(reconciliation.contains("requestUpdate()"))
        assertFalse(reconciliation.contains("profilePrefs.putString"))
        assertFalse(reconciliation.contains("profilePrefs.remove"))
    }
}
