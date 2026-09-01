package com.ruben.launcherruby.ui.home.telemetry

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeThermalProtectionContractTest {
    private val homeActivity = File(
        "src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt"
    ).readText()
    private val phoneController = File(
        "src/main/java/com/ruben/launcherruby/ui/home/HomePhoneCardController.kt"
    ).readText()
    private val themeMotionController = File(
        "src/main/java/com/ruben/launcherruby/ui/home/theme/HomeThemeMotionController.kt"
    ).readText()

    @Test
    fun thermalWatchdogHasItsOwnTenSecondCadence() {
        val clock = kotlinBlock(homeActivity, "private fun iniciarRelojCoroutine()")
        val watchdog = kotlinBlock(homeActivity, "private fun iniciarVigilanciaTermicaCoroutine()")

        assertFalse(clock.contains("comprobarSaludTermica()"))
        assertTrue(watchdog.contains("comprobarSaludTermica()"))
        assertTrue(watchdog.contains("delay(THERMAL_WATCHDOG_INTERVAL_MS)"))
        assertTrue(homeActivity.contains("private const val THERMAL_WATCHDOG_INTERVAL_MS = 10_000L"))
    }

    @Test
    fun hotThermalStateIsInjectedAndPausesPhoneBackgroundCentrally() {
        val thermalBudget = kotlinBlock(homeActivity, "private val thermalBudgetController by lazy")
        val phoneCard = normalizeWhitespace(
            kotlinBlock(homeActivity, "private val phoneCardController:")
        )

        assertTrue(phoneCard.contains("thermalLevelProvider = { LauncherEventBus.health.value.thermalLevel }"))
        assertTrue(phoneCard.contains(
            "motionSuppressedBySpeedProvider = { thermalBudgetController.motionSuppressedBySpeed }"
        ))
        assertTrue(thermalBudget.contains("views.phoneAnimatedBackground?.pausarAnimador()"))
        assertTrue(thermalBudget.contains("phoneCardController.onMotionPolicyChanged()"))
        assertTrue(phoneController.contains("thermalLevelProvider: () -> ThermalLevel"))
        assertTrue(phoneController.contains("motionSuppressedBySpeedProvider: () -> Boolean"))
        assertTrue(phoneController.contains("fun onMotionPolicyChanged()"))
        assertTrue(phoneController.contains("HomePhoneBackgroundMotionPolicy.shouldAnimate("))
        assertTrue(phoneController.contains(
            "motionSuppressedBySpeed = motionSuppressedBySpeedProvider()"
        ))
        assertTrue(kotlinBlock(homeActivity, "private fun aplicarEstadoMarchaAtras(")
            .contains("phoneCardController.onMotionPolicyChanged()"))
        assertTrue(kotlinBlock(
            themeMotionController,
            "private fun applyMotionPreference(snapshot: Environment)"
        ).contains("port.notifyPhoneMotionPolicy()"))
    }

    private fun kotlinBlock(source: String, marker: String): String {
        val markerIndex = source.indexOf(marker)
        require(markerIndex >= 0) { "Missing Kotlin block $marker" }
        val openingBrace = source.indexOf('{', markerIndex)
        require(openingBrace >= 0) { "Missing opening brace for $marker" }
        var depth = 0
        var index = openingBrace
        while (index < source.length) {
            when (source[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(openingBrace + 1, index)
                }
            }
            index++
        }
        error("Unclosed Kotlin block $marker")
    }

    private fun normalizeWhitespace(source: String): String =
        source.replace(Regex("\\s+"), " ").trim()
}
