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
    fun `profile cache remembers a resolved null and centralizes invalidation`() {
        val profileAccessor = source.substringAfter("private fun perfilActual()")
            .substringBefore("private val packageMetadataResolver")

        assertTrue(source.contains("private var perfilCacheResolved = false"))
        assertTrue(source.contains("private fun invalidatePerfilCache()"))
        assertTrue(profileAccessor.contains("if (perfilCacheResolved) return perfilCache"))
        assertTrue(profileAccessor.contains("perfilCacheResolved = true"))
        assertTrue(source.split("invalidatePerfilCache()").size >= 6)

        val sessionCallback = source.substringAfter("private fun onSessionControllerChanged")
            .substringBefore("private fun publishNextTrack")
        assertFalse(sessionCallback.contains("perfilCache = null"))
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
