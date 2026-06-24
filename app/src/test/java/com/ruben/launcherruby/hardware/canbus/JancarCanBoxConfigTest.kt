package com.ruben.launcherruby.hardware.canbus

import org.junit.Assert.assertEquals
import org.junit.Test

class JancarCanBoxConfigTest {

    @Test fun diagnosticLines_incluyeCamposDisponiblesYMarcaAusentes() {
        val config = JancarCanBoxConfig(
            source = "provider:canbox",
            brand = "Citroen",
            model = "C4",
            year = "",
            canbox = "Raise",
            protocol = "RZC",
            carCode = "123",
            subId = ""
        )

        assertEquals(
            listOf(
                "source=provider:canbox",
                "brand=Citroen",
                "model=C4",
                "year=--",
                "config=--",
                "canbox=Raise",
                "protocol=RZC",
                "canboxId=--",
                "carCode=123",
                "subId=--",
                "error=--"
            ),
            config.toDiagnosticLines()
        )
    }
}
