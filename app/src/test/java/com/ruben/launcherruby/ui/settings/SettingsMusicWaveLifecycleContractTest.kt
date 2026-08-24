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
    private val nonWaveControllers = listOf(
        "facade" to File(
            "src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicController.kt"
        ).readText(),
        "background" to File(
            "src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicBackgroundController.kt"
        ).readText(),
        "presentation" to File(
            "src/main/java/com/ruben/launcherruby/ui/settings/SettingsMusicPresentationController.kt"
        ).readText()
    )

    @Test
    fun waveControllerOwnsWaveKeyWeakBindingPermissionAndReactiveDialog() {
        val waveCode = KotlinSourceContract.code(waveController)

        assertTrue(waveCode.contains("WeakReference<TabFeaturesMusicBinding>"))
        assertTrue(waveCode.contains("Manifest.permission.RECORD_AUDIO"))
        assertTrue(waveCode.contains("activity.requestPermissions"))
        assertTrue(waveCode.contains("showReactivePopup"))
        assertTrue(waveController.contains("\"Modo Reactivo\""))
        assertTrue(
            waveController.contains(
                "\"Se requiere acceso al micrófono para visualizar el audio en tiempo real.\""
            )
        )
        assertEquals(
            setOf("Prefs.Key.WAVE_MODE"),
            Regex("Prefs\\.Key\\.[A-Z_]+")
                .findAll(waveCode)
                .map { it.value }
                .toSet()
        )
    }

    @Test
    fun otherMusicControllersDoNotOwnWaveResources() {
        nonWaveControllers.forEach { (name, source) ->
            val executable = KotlinSourceContract.code(source)
            listOf(
                "WeakReference",
                "Manifest.permission.RECORD_AUDIO",
                "requestPermissions",
                "showReactivePopup",
                "Prefs.Key.WAVE_MODE"
            ).forEach { forbidden ->
                assertFalse("$name unexpectedly owns $forbidden", executable.contains(forbidden))
            }
            listOf(
                "\"Modo Reactivo\"",
                "\"Se requiere acceso al micrófono para visualizar el audio en tiempo real.\"",
                "\"ENTENDIDO\""
            ).forEach { forbiddenLiteral ->
                assertFalse(
                    "$name unexpectedly owns $forbiddenLiteral",
                    source.contains(forbiddenLiteral)
                )
            }
        }
    }

    @Test
    fun waveSelectionGetsBindingThenGuardsDetachedViewBeforeUpdates() {
        val updateSelection = KotlinSourceContract.methodBody(waveController, "updateWaveSelection")

        val statements = listOf(
            "val binding = waveBinding?.get() ?: return",
            "if (!binding.root.isAttachedToWindow) return",
            "updateButtonState(binding.btnWaveOff, mode == WAVE_OFF)",
            "updateButtonState(binding.btnWaveSimulated, mode == WAVE_SIMULATED)",
            "updateButtonState(binding.btnWaveReactive, mode == WAVE_REACTIVE)"
        )
        statements.forEach { statement ->
            assertEquals(1, KotlinSourceContract.occurrences(updateSelection, statement))
        }
        assertOrdered(updateSelection, *statements.toTypedArray())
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
    fun activateReactiveWritesOnlyInGrantedBranchAndRequestsOnlyInDeniedBranch() {
        val activateReactive = KotlinSourceContract.methodBody(waveController, "activateReactive")
        val condition =
            "ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) == " +
                "PackageManager.PERMISSION_GRANTED"
        val (grantedBranch, deniedBranch) = KotlinSourceContract.ifBranchesAfter(
            activateReactive,
            condition
        )
        val directMethod = KotlinSourceContract.directStatements(activateReactive)
        val grantedStatements = KotlinSourceContract.directStatements(grantedBranch)
        val deniedStatements = KotlinSourceContract.directStatements(deniedBranch)
        val reactiveWrite = "profilePrefs.putString(Prefs.Key.WAVE_MODE, WAVE_REACTIVE)"
        val permissionRequest =
            "activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), " +
                "SettingsMusicController.REQ_RECORD_AUDIO)"

        assertEquals(1, KotlinSourceContract.occurrences(activateReactive, condition))
        assertEquals(0, KotlinSourceContract.occurrences(directMethod, reactiveWrite))
        assertEquals(0, KotlinSourceContract.occurrences(directMethod, permissionRequest))
        assertEquals(1, KotlinSourceContract.occurrences(grantedStatements, reactiveWrite))
        assertEquals(0, KotlinSourceContract.occurrences(grantedStatements, permissionRequest))
        assertEquals(0, KotlinSourceContract.occurrences(deniedStatements, reactiveWrite))
        assertEquals(1, KotlinSourceContract.occurrences(deniedStatements, permissionRequest))
        assertEquals(1, KotlinSourceContract.occurrences(activateReactive, reactiveWrite))
        assertEquals(1, KotlinSourceContract.occurrences(activateReactive, permissionRequest))
    }

    @Test
    fun permissionGrantedCallbackPerformsTheExactReactiveWrite() {
        val permissionGranted = KotlinSourceContract.directMethodStatements(
            waveController,
            "onRecordAudioPermissionGranted"
        )
        val reactiveWrite = "profilePrefs.putString(Prefs.Key.WAVE_MODE, WAVE_REACTIVE)"

        assertEquals(1, KotlinSourceContract.occurrences(permissionGranted, reactiveWrite))
        assertOrdered(
            permissionGranted,
            reactiveWrite,
            "updateWaveSelection(WAVE_REACTIVE)",
            "AlertUtils.show(activity,"
        )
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
