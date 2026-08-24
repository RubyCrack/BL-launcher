package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsDisplayDelegationContractTest {
    private val displayController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsDisplayController.kt"
    ).readText()
    private val themeMotionController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsThemeMotionController.kt"
    ).readText()
    private val brightnessController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsBrightnessController.kt"
    ).readText()

    @Test
    fun facadeDelegatesThemeMotionBrightnessAndStoredBrightnessExactlyOnce() {
        assertOnlyDirectCall("bindDarkMode", "themeMotionController.bind(binding)")
        assertOnlyDirectCall("bindBrightness", "brightnessController.bind(binding)")
        assertOnlyDirectCall("applyStoredBrightness", "brightnessController.applyStoredBrightness()")
    }

    @Test
    fun facadeKeepsNightAndLedUntilTheirDedicatedExtraction() {
        assertEquals(1, KotlinSourceContract.occurrences(displayController, "fun bindNoche("))
        assertEquals(1, KotlinSourceContract.occurrences(displayController, "fun bindLed("))
    }

    @Test
    fun facadeOwnsNoneOfTheExtractedPreferenceKeys() {
        extractedPreferenceKeys.forEach { key ->
            assertFalse(KotlinSourceContract.code(displayController).contains(key))
        }
    }

    @Test
    fun delegatesOwnTheirExactPreferenceDomains() {
        assertEquals(themeMotionPreferenceKeys, preferenceKeys(themeMotionController))
        assertEquals(brightnessPreferenceKeys, preferenceKeys(brightnessController))
    }

    @Test
    fun motionDelegateRetainsSinglePolicyAndCallbackCadence() {
        val code = KotlinSourceContract.code(themeMotionController)
        val motionSetup = KotlinSourceContract.methodBody(themeMotionController, "configureMotionButtons")
        val selectMode = KotlinSourceContract.lambdaBodyAfter(motionSetup, "fun selectMode")
        val switchToggled = KotlinSourceContract.lambdaBodyAfter(motionSetup, "fun onSwitchToggled")

        assertEquals(3, KotlinSourceContract.occurrences(code, "MotionSettingsManager.normalize("))
        assertEquals(3, KotlinSourceContract.occurrences(code, "MotionSettingsManager.config(profilePrefs)"))
        assertEquals(1, KotlinSourceContract.occurrences(selectMode, "applyMotionSettings()"))
        assertEquals(1, KotlinSourceContract.occurrences(switchToggled, "applyMotionSettings()"))
        assertEquals(0, KotlinSourceContract.occurrences(
            KotlinSourceContract.directMethodStatements(themeMotionController, "bind"),
            "applyMotionSettings()"
        ))
    }

    @Test
    fun brightnessBindAndStoredApplyNeverPersistWithoutUserAction() {
        val bind = KotlinSourceContract.methodBody(brightnessController, "bind")
        val storedApply = KotlinSourceContract.methodBody(brightnessController, "applyStoredBrightness")

        assertEquals(0, KotlinSourceContract.occurrences(
            KotlinSourceContract.directMethodStatements(brightnessController, "bind"),
            "profilePrefs.put"
        ))
        assertEquals(0, KotlinSourceContract.occurrences(storedApply, "profilePrefs.put"))
        assertEquals(1, KotlinSourceContract.occurrences(
            bind,
            "updateMode(profilePrefs.getString(Prefs.Key.BRILLO_MODO, \"manual\") == \"manual\", false)"
        ))
        assertEquals(1, KotlinSourceContract.occurrences(
            storedApply,
            "if (profilePrefs.getString(Prefs.Key.BRILLO_MODO, \"manual\") == \"manual\")"
        ))
        assertEquals(1, KotlinSourceContract.occurrences(storedApply, "applyBrightness("))
    }

    @Test
    fun sourceContractsIgnoreCommentAndLiteralDecoys() {
        val source = """
            fun bindBrightness(binding: Any) {
                // brightnessController.bind(binding)
                val decoy = "brightnessController.bind(binding)"
                brightnessController.bind(binding)
            }
        """.trimIndent()

        val direct = KotlinSourceContract.directMethodStatements(source, "bindBrightness")

        assertEquals(1, KotlinSourceContract.occurrences(direct, "brightnessController.bind(binding)"))
    }

    private fun assertOnlyDirectCall(method: String, expected: String) {
        val direct = KotlinSourceContract.directMethodStatements(displayController, method)

        assertEquals(1, KotlinSourceContract.occurrences(direct, expected))
        assertEquals(1, KotlinSourceContract.occurrences(displayController, expected))
        assertTrue(KotlinSourceContract.normalize(direct).contains(KotlinSourceContract.normalize(expected)))
    }

    private fun preferenceKeys(source: String): Set<String> =
        Regex("Prefs\\.Key\\.[A-Z_]+")
            .findAll(KotlinSourceContract.code(source))
            .map { it.value }
            .toSet()

    private companion object {
        val themeMotionPreferenceKeys = setOf(
            "Prefs.Key.MODO_OSCURO",
            "Prefs.Key.PANTALLA_ON",
            "Prefs.Key.MOTION_MODE",
            "Prefs.Key.MOTION_CUSTOM_TOUCH",
            "Prefs.Key.MOTION_CUSTOM_TRANSITIONS",
            "Prefs.Key.MOTION_CUSTOM_AMBIENT",
            "Prefs.Key.MOTION_CUSTOM_GLOW",
            "Prefs.Key.MOTION_CUSTOM_FFT",
            "Prefs.Key.MOTION_CUSTOM_CANVAS",
            "Prefs.Key.MOTION_CUSTOM_MAP",
            "Prefs.Key.REDUCE_MOTION_WHILE_DRIVING"
        )
        val brightnessPreferenceKeys = setOf(
            "Prefs.Key.BRILLO_MODO",
            "Prefs.Key.BRILLO_VALOR"
        )
        val extractedPreferenceKeys = themeMotionPreferenceKeys + brightnessPreferenceKeys
    }
}
