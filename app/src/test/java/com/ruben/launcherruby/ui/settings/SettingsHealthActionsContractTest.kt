package com.ruben.launcherruby.ui.settings

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsHealthActionsContractTest {
    private val actions = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthActionsController.kt"
    )
    private val healthController = File(
        "src/main/java/com/ruben/launcherruby/ui/settings/SettingsHealthStatusController.kt"
    ).readText()

    @Test
    fun actionsControllerOwnsEveryHealthActionBinding() {
        val source = actions.readText()

        listOf(
            "fun bindTorque(button: TextView)",
            "fun bindMap(button: TextView)",
            "fun bindTelemetrySource(binding: TabAdvancedTelemetryBinding)",
            "fun bindAlerts(button: TextView, diagnostics: LauncherDiagnostics.Snapshot)",
            "fun bindRadioMode(binding: TabAdvancedDiagnosticsBinding)"
        ).forEach { signature -> assertTrue(source.contains(signature)) }
    }

    @Test
    fun mapsUsesGooglePackageThenGenericGeoFallbackInsideRunCatching() {
        val source = actions.readText()
        val maps = block(source, "fun bindMap")
        val googlePackage = maps.indexOf("setPackage(\"com.google.android.apps.maps\")")
        val genericFallback = maps.indexOf("else Intent(Intent.ACTION_VIEW, uri)")

        assertTrue(googlePackage >= 0)
        assertTrue(genericFallback > googlePackage)
        assertTrue(maps.contains("runCatching { activity.startActivity(target) }"))
    }

    @Test
    fun radioModeResolvesTheSharedPresetBeforeWritingExactKeys() {
        val radio = block(actions.readText(), "fun bindRadioMode")

        assertTrue(radio.contains("SettingsRadioModePresetPolicy.resolve"))
        listOf(
            "Prefs.Key.RADIO_REAL_MODE",
            "Prefs.Key.THERMAL_WATCHDOG_ON",
            "Prefs.Key.ANIMATED_BG_MODE",
            "Prefs.Key.WAVE_MODE",
            "Prefs.Key.MUSIC_PROGRESS_STYLE",
            "Prefs.Key.MUSICA_PKG_PREF",
            "Prefs.Key.NEON_GLOW_ON",
            "Prefs.Key.METAL_GLOW_ON",
            "Prefs.Key.THERMAL_GLOW_ON"
        ).forEach { key -> assertTrue(radio.contains(key)) }
    }

    @Test
    fun healthCoordinatorDelegatesAndroidActionsWithoutLaunchingOrWritingPreferences() {
        assertFalse(healthController.contains("startActivity"))
        assertFalse(healthController.contains("profilePrefs.put"))
        listOf(
            "actionsController.bindTorque(binding.btnOpenTorque)",
            "actionsController.bindMap(binding.btnTestMap)",
            "actionsController.bindTelemetrySource(binding)",
            "actionsController.bindAlerts(binding.btnShowDiagnosticAlerts, diagnostics)",
            "actionsController.bindRadioMode(binding)"
        ).forEach { delegation -> assertTrue(healthController.contains(delegation)) }
    }

    private fun block(source: String, marker: String): String {
        val start = source.indexOf(marker)
        require(start >= 0) { "Missing $marker" }
        val openingBrace = source.indexOf('{', start)
        var depth = 0
        for (index in openingBrace until source.length) {
            when (source[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(start, index + 1)
                }
            }
        }
        error("Unclosed $marker")
    }
}
