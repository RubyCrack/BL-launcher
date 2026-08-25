package com.ruben.launcherruby.hardware.canbus

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetrySourceRefreshContractTest {

    @Test
    fun `registration refreshes telemetry source before connecting`() {
        val source = source("hardware/canbus/CarTelemetryManager.kt")
        val registrar = source.substringAfter("fun registrar()")
            .substringBefore("private fun isTorqueInstalled")

        assertTrue(registrar.indexOf("refreshTelemetrySource()") < registrar.indexOf("connectionController.start()"))
    }

    @Test
    fun `home refreshes telemetry source whenever it resumes`() {
        val source = source("ui/activities/HomeActivity.kt")
        val onResume = source.substringAfter("override fun onResume()")
            .substringBefore("private fun consumePendingProfileRefresh")

        assertTrue(onResume.contains("viewModel.carManager.refreshTelemetrySource()"))
    }

    private fun source(relativePath: String): String =
        File("src/main/java/com/ruben/launcherruby/$relativePath").readText()
}
