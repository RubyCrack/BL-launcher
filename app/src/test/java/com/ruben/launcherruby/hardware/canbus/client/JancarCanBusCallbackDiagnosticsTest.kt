package com.ruben.launcherruby.hardware.canbus.client

import org.junit.Assert.assertEquals
import org.junit.Test

class JancarCanBusCallbackDiagnosticsTest {

    @Test fun cabinChanges_nameEveryOpeningTransition() {
        val before = JancarCanBusClient.CabinSnapshot(
            frontLeftDoor = 0,
            frontRightDoor = 0,
            rearLeftDoor = 0,
            rearRightDoor = 0,
            trunk = 0,
            bonnet = 0
        )
        val after = before.copy(
            rearLeftDoor = 1,
            trunk = 1,
            bonnet = 1
        )

        assertEquals(
            "rearLeftDoor:0->1+trunk:0->1+bonnet:0->1",
            after.changesFrom(before)
        )
    }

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
