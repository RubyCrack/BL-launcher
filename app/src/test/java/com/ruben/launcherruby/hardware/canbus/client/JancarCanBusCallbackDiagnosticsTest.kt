package com.ruben.launcherruby.hardware.canbus.client

import org.junit.Assert.assertEquals
import org.junit.Test

class JancarCanBusCallbackDiagnosticsTest {



    @Test fun diagnosticLines_ordenaCallbacksYMarcaAusenciaDeEventos() {
        val diagnostics = JancarCanBusClient.CallbackDiagnostics(
            counts = mapOf(
                "TPMS" to 2,
                "HVAC" to 1,
                "BACK_VIEW" to 3
            )
        )

        assertEquals(
            listOf(
                "BACK_VIEW=3",
                "HVAC=1",
                "TPMS=2"
            ),
            diagnostics.toDiagnosticLines()
        )

        assertEquals(
            listOf("none=0"),
            JancarCanBusClient.CallbackDiagnostics().toDiagnosticLines()
        )
    }
}
