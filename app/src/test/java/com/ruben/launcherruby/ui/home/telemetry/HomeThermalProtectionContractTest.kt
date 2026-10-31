package com.ruben.launcherruby.ui.home.telemetry

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeThermalProtectionContractTest {
    private val homeActivity = File(
        "src/main/java/com/ruben/launcherruby/ui/home/dashboard/HomeDashboardCoordinator.kt"
    ).readText()
    private val host = File("src/main/java/com/ruben/launcherruby/ui/activities/HomeActivity.kt").readText()
    private val phoneController = File(
        "src/main/java/com/ruben/launcherruby/ui/home/HomePhoneCardController.kt"
    ).readText()
    private val themeMotionController = File(
        "src/main/java/com/ruben/launcherruby/ui/home/theme/HomeThemeMotionController.kt"
    ).readText()

    @Test
    fun thermalWatchdogHasItsOwnTenSecondCadence() {
        val periodicTasks = File("src/main/java/com/ruben/launcherruby/ui/home/HomePeriodicTasksController.kt").readText()
        val clock = kotlinBlock(periodicTasks, "fun startClock()")
        val watchdog = kotlinBlock(periodicTasks, "fun startThermalWatchdog()")

        assertFalse(clock.contains("checkThermalHealth()"))
        assertTrue(watchdog.contains("if (port.isThermalWatchdogEnabled()) port.checkThermalHealth()"))
        assertTrue(watchdog.contains("waitForNextTick(THERMAL_INTERVAL_MS)"))
        assertTrue(periodicTasks.contains("const val THERMAL_INTERVAL_MS = 10_000L"))
        assertTrue(host.contains("override fun isThermalWatchdogEnabled() = prefsCache.thermalWatchdogOn"))
        assertTrue(host.contains("override suspend fun checkThermalHealth() = telemetryCoordinator.checkThermalHealth()"))
    }

    @Test
    fun hotThermalStateIsInjectedAndPausesPhoneBackgroundCentrally() {
        val thermalBudget = kotlinBlock(host, "internal fun createTelemetryThermalBudget()")
        val phoneCard = normalizeWhitespace(
            kotlinBlock(homeActivity, "internal val phoneCardController:")
        )

        assertTrue(phoneCard.contains("thermalLevelProvider = { LauncherEventBus.health.value.thermalLevel }"))
        assertTrue(phoneCard.contains(
            "motionSuppressedBySpeedProvider = { (output?.motionSuppressedBySpeed?.invoke() == true) }"
        ))
        val coordinator = File("src/main/java/com/ruben/launcherruby/ui/home/telemetry/HomeTelemetryCoordinator.kt").readText()
        assertTrue(coordinator.contains("budgetController ?: checkNotNull(output?.createThermalBudget).invoke()"))
        assertTrue(coordinator.contains("if (activity != null) thermalBudget.onThermalUpdate(level, tempC)"))
        assertTrue(host.contains("createThermalBudget = ::createTelemetryThermalBudget"))
        assertTrue(coordinator.contains("suspend fun checkThermalHealth() = hmiSafetyController.checkThermalHealth()"))
        assertTrue(thermalBudget.contains("dashboardCoordinator.perfDashboard?.setThermalLevel(level)"))
        assertTrue(thermalBudget.contains("views.phoneAnimatedBackground?.pausarAnimador()"))
        assertTrue(thermalBudget.contains("dashboardCoordinator.phoneCardController.onMotionPolicyChanged()"))
        assertTrue(phoneController.contains("thermalLevelProvider: () -> ThermalLevel"))
        assertTrue(phoneController.contains("motionSuppressedBySpeedProvider: () -> Boolean"))
        assertTrue(phoneController.contains("fun onMotionPolicyChanged()"))
        assertTrue(phoneController.contains("HomePhoneBackgroundMotionPolicy.shouldAnimate("))
        assertTrue(phoneController.contains(
            "motionSuppressedBySpeed = motionSuppressedBySpeedProvider()"
        ))
        assertTrue(kotlinBlock(homeActivity, "internal fun aplicarEstadoMarchaAtras(")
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
