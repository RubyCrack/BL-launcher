package com.ruben.launcherruby.features.music

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicManagerSourceProfileDelegationContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt"
    ).readText()

    @Test
    fun `manager delegates source profile and package normalization rules`() {
        assertTrue(source.contains("private val sourceProfileResolver = MusicSourceProfileResolver()"))
        assertTrue(source.contains("sourceProfileResolver.source(sourceInput(packageName, mediaSource))"))
        assertTrue(source.contains("sourceProfileResolver.profile("))
        assertTrue(source.contains("sourceProfileResolver.fallbackProfile(packageName)"))
        assertTrue(source.contains("sourceProfileResolver.resolvePackages("))
        assertTrue(source.contains("resolveSessionPackages(ctrlPackage).persistentPackage"))
        assertTrue(source.contains("resolveSessionPackages(ctrlPackage, mediaSource).visualPackage"))
        assertFalse(source.contains("sourceProfileResolver.persistentPackage("))
        assertFalse(source.contains("sourceProfileResolver.visualPackage("))

        assertFalse(source.contains("GENERIC_RADIO_PROFILE"))
        assertFalse(source.contains("PROXY_RADIO_PROFILE"))
        assertFalse(source.contains("PERFILES_FALLBACK"))
        assertFalse(source.contains("data class AppProfile("))
    }
}
