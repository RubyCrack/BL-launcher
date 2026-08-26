package com.ruben.launcherruby.features.music

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicManagerPackageMetadataDelegationContractTest {
    private val source = File(
        "src/main/java/com/ruben/launcherruby/features/music/MusicManager.kt"
    ).readText()

    @Test
    fun `manager delegates package metadata and fallback ordering`() {
        assertTrue(source.contains("private val packageMetadataResolver = MusicPackageMetadataResolver("))
        assertTrue(source.contains("packageMetadataResolver.preload(packageName, generation)"))
        assertTrue(source.contains("packageMetadataResolver.resolveFallback("))
        assertTrue(source.contains("packageMetadataResolver.labelFor(packageName)"))
        assertTrue(source.contains("packageMetadataResolver.clear()"))

        assertFalse(source.contains("private val appLabelCache"))
        assertFalse(source.contains("private val appLabelLoadGate"))
        assertFalse(source.contains("private val fallbackLookupGate"))
        assertFalse(source.contains("context.packageManager.getApplicationInfo"))
    }
}
