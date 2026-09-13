package com.ruben.launcherruby.hardware.canbus

import com.ruben.launcherruby.ui.home.JavapBytecode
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
        JavapBytecode.assertInOrder(
            JavapBytecode.method(
                "com.ruben.launcherruby.ui.activities.HomeActivity\$resumeCoordinator\$2\$1",
                "public void refreshTelemetrySource();"
            ),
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
