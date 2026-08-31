package com.ruben.launcherruby.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AndroidSettingsExternalAppMemoryBackendTest {

    @Test
    fun cachesMissingPackageManagerLabelAndKeepsPackageNameFallback() {
        var packageManagerLookups = 0
        val backend = AndroidSettingsExternalAppMemoryBackend(
            launcherPackageName = "launcher.app",
            loadPackageManagerLabel = {
                packageManagerLookups += 1
                null
            }
        )

        val packageName = "missing.app"
        assertNull(backend.loadLabel(packageName))
        assertEquals(packageName, backend.loadLabel(packageName) ?: packageName)
        assertEquals(1, packageManagerLookups)
    }
}
