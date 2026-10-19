package com.ruben.launcherruby.ui.home.telemetry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ThermalZonePolicyTest {

    @Test fun diagnosticSelectionIdentifiesTheZoneActuallyUsedByTheWatchdog() {
        val zones = listOf(
            ThermalZonePolicy.Zone("battery", "90000", "thermal_zone0"),
            ThermalZonePolicy.Zone("soc", "76000", "thermal_zone1")
        )
        val reading = ThermalZonePolicy.selectReading(zones)!!
        assertEquals(76, reading.temperatureC)
        assertEquals("soc", reading.type)
        assertEquals("thermal_zone1", reading.name)
    }

    @Test fun selectsTheHottestRelevantCpuSocOrMtkZone() {
        val selected = ThermalZonePolicy.selectReading(
            listOf(
                ThermalZonePolicy.Zone("battery", "90000"),
                ThermalZonePolicy.Zone("cpu-thermal", "72000"),
                ThermalZonePolicy.Zone("soc", "76000"),
                ThermalZonePolicy.Zone("mtktscpu", "74000")
            )
        )

        assertEquals(76, selected?.temperatureC)
    }

    @Test fun fallsBackToTheHottestValidGenericZoneWhenRelevantZonesAreMissing() {
        val selected = ThermalZonePolicy.selectReading(
            listOf(
                ThermalZonePolicy.Zone("battery", "61000"),
                ThermalZonePolicy.Zone("skin", "68000"),
                ThermalZonePolicy.Zone("usb", "65000")
            )
        )

        assertEquals(68, selected?.temperatureC)
    }

    @Test fun mediaTekBatteryPmicAndChargerDoNotDisplaceAValidCpuZone() {
        val selected = ThermalZonePolicy.selectReading(
            listOf(
                ThermalZonePolicy.Zone("cpu-thermal", "72000"),
                ThermalZonePolicy.Zone("mtktsbattery", "95000"),
                ThermalZonePolicy.Zone("mtktspmic", "96000"),
                ThermalZonePolicy.Zone("mtktscharger", "97000")
            )
        )

        assertEquals(72, selected?.temperatureC)
    }

    @Test fun ignoresMalformedAndOutOfRangeReadings() {
        val selected = ThermalZonePolicy.selectReading(
            listOf(
                ThermalZonePolicy.Zone("cpu", "broken"),
                ThermalZonePolicy.Zone("soc", "151000"),
                ThermalZonePolicy.Zone("battery", "-1000"),
                ThermalZonePolicy.Zone("skin", "70000")
            )
        )

        assertEquals(70, selected?.temperatureC)
    }

    @Test fun returnsNullWhenEveryReadingIsInvalid() {
        val selected = ThermalZonePolicy.selectReading(
            listOf(
                ThermalZonePolicy.Zone(null, null),
                ThermalZonePolicy.Zone("cpu", "151"),
                ThermalZonePolicy.Zone("soc", "-1")
            )
        )

        assertNull(selected)
    }
}
