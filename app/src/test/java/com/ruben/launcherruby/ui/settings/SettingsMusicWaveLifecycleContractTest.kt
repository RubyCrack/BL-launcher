package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsMusicWaveLifecycleContractTest {
    private val waveController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicWaveController.kt"
    ).readText()

    @Test
    fun waveControllerOwnsTheOnlyMusicWeakBinding() {
        val waveCode = KotlinSourceContract.code(waveController)

        assertTrue(waveCode.contains("WeakReference<TabFeaturesMusicBinding>"))
        assertEquals(
            setOf("Prefs.Key.WAVE_MODE"),
            Regex("Prefs\\.Key\\.[A-Z_]+")
                .findAll(waveCode)
                .map { it.value }
                .toSet()
        )
    }

    @Test
    fun waveSelectionSkipsDetachedBindings() {
        val updateSelection = KotlinSourceContract.methodBody(waveController, "updateWaveSelection")

        assertTrue(updateSelection.contains("root.isAttachedToWindow"))
        assertTrue(updateSelection.contains("return"))
    }

    @Test
    fun dismissDialogsDismissesDialogThenClearsWeakBinding() {
        val dismissDialogs = KotlinSourceContract.directMethodStatements(waveController, "dismissDialogs")

        assertOrdered(
            dismissDialogs,
            "activeDialog?.dismiss()",
            "activeDialog = null",
            "waveBinding?.clear()",
            "waveBinding = null"
        )
    }

    @Test
    fun reactiveModeIsPersistedOnlyAfterPermissionIsGranted() {
        val activateReactive = KotlinSourceContract.methodBody(waveController, "activateReactive")
        val permissionGranted = KotlinSourceContract.directMethodStatements(
            waveController,
            "onRecordAudioPermissionGranted"
        )

        assertTrue(activateReactive.contains("PackageManager.PERMISSION_GRANTED"))
        assertTrue(activateReactive.contains("activity.requestPermissions"))
        assertFalse(activateReactive.substringAfter("else").contains("Prefs.Key.WAVE_MODE"))
        assertEquals(1, KotlinSourceContract.occurrences(permissionGranted, "Prefs.Key.WAVE_MODE"))
    }

    private fun assertOrdered(source: String, vararg expected: String) {
        val normalizedSource = KotlinSourceContract.normalize(source)
        var previousIndex = -1
        expected.forEach { statement ->
            val index = normalizedSource.indexOf(KotlinSourceContract.normalize(statement))
            assertTrue("Missing statement: $statement", index >= 0)
            assertTrue("Statement is out of order: $statement", index > previousIndex)
            previousIndex = index
        }
    }
}
