package com.ruben.launcherruby.hardware.canbus

import com.ruben.launcherruby.ui.home.JavapBytecode
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetrySourceRefreshContractTest {
    @Test
    fun retiredSourceFallsBackToAutoAndKeepsNativeChoices() {
        assertEquals(CarTelemetryManager.SOURCE_AUTO, CarTelemetryManager.normalizeTelemetrySource("torque"))
        assertEquals(CarTelemetryManager.SOURCE_AUTOAI, CarTelemetryManager.normalizeTelemetrySource("AUTOAI"))
        assertEquals(CarTelemetryManager.SOURCE_ICAR, CarTelemetryManager.normalizeTelemetrySource("icar"))
    }


    @Test
    fun `registration refreshes telemetry source before connecting`() {
        val source = source("hardware/canbus/CarTelemetryManager.kt")
        val registrar = source.substringAfter("fun registrar()")
            .substringBefore("private fun onPowerChanged")

        assertTrue(registrar.indexOf("refreshTelemetrySource()") < registrar.indexOf("connectionController.start()"))
    }

    @Test
    fun `registration reconciles retained freshness after source refresh and before connecting`() {
        val source = source("hardware/canbus/CarTelemetryManager.kt")
        val registrar = source.substringAfter("fun registrar()")
            .substringBefore("private fun onPowerChanged")

        assertTrue(
            registrar.indexOf("refreshTelemetrySource()") <
                registrar.indexOf("reconcileTelemetryFreshness(elapsedRealtime())")
        )
        assertTrue(
            registrar.indexOf("reconcileTelemetryFreshness(elapsedRealtime())") <
                registrar.indexOf("connectionController.start()")
        )
    }

    @Test
    fun `freshness boundary consumes pending state and cancels delayed publication`() {
        val source = source("hardware/canbus/CarTelemetryManager.kt")
        val helper = source.substringAfter("private fun reconcileTelemetryFreshness(nowMs: Long)")
            .substringBefore("private fun applyTelemetryTimeouts")

        assertTrue(helper.contains("pendingState = null"))
        assertTrue(helper.contains("emitJob?.cancel()"))
        assertTrue(helper.indexOf("pendingState = null") < helper.indexOf("emitJob?.cancel()"))
        assertTrue(helper.indexOf("emitJob = null") < helper.indexOf("_state.value = reconciled"))
    }

    @Test
    fun `home refreshes telemetry source whenever it resumes`() {
        JavapBytecode.assertInOrder(
            JavapBytecode.method(
                "com.ruben.launcherruby.ui.home.startup.HomeStartupTasks\$resume\$1",
                "public void refreshTelemetrySource();"
            ),
            JavapBytecode.invocation("HomeTelemetryCoordinator.refreshTelemetrySource:")
        )
        JavapBytecode.assertInOrder(
            JavapBytecode.method(
                "com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryCoordinator",
                "public final void refreshTelemetrySource();"
            ),
            JavapBytecode.invocation("HomeActivity.getViewModel\$app:"),
            JavapBytecode.invocation("HomeViewModel.getCarManager:"),
            JavapBytecode.invocation("CarTelemetryManager.refreshTelemetrySource:")
        )
        JavapBytecode.assertInOrder(
            JavapBytecode.method(
                "com.ruben.launcherruby.ui.home.startup.HomeResumeCoordinator",
                "public final com.ruben.launcherruby.ui.home.startup.HomeResumeResult resume();"
            ),
            JavapBytecode.invocation("HomeResumePort.refreshTelemetrySource:")
        )
    }

    private fun source(relativePath: String): String =
        File("src/main/java/com/ruben/launcherruby/$relativePath").readText()
}
