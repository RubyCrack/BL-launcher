package com.ruben.launcherruby.ui.home.telemetry

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ThermalZonePolicyTest {

    @Test fun selectsTheHottestRelevantCpuSocOrMtkZone() {
        val selected = ThermalZonePolicy.select(
            listOf(
                ThermalZonePolicy.Zone("battery", "90000"),
                ThermalZonePolicy.Zone("cpu-thermal", "72000"),
                ThermalZonePolicy.Zone("soc", "76000"),
                ThermalZonePolicy.Zone("mtktscpu", "74000")
            )
        )

        assertEquals(76, selected)
    }

    @Test fun fallsBackToTheHottestValidGenericZoneWhenRelevantZonesAreMissing() {
        val selected = ThermalZonePolicy.select(
            listOf(
                ThermalZonePolicy.Zone("battery", "61000"),
                ThermalZonePolicy.Zone("skin", "68000"),
                ThermalZonePolicy.Zone("usb", "65000")
            )
        )

        assertEquals(68, selected)
    }

    @Test fun mediaTekBatteryPmicAndChargerDoNotDisplaceAValidCpuZone() {
        val selected = ThermalZonePolicy.select(
            listOf(
                ThermalZonePolicy.Zone("cpu-thermal", "72000"),
                ThermalZonePolicy.Zone("mtktsbattery", "95000"),
                ThermalZonePolicy.Zone("mtktspmic", "96000"),
                ThermalZonePolicy.Zone("mtktscharger", "97000")
            )
        )

        assertEquals(72, selected)
    }

    @Test fun ignoresMalformedAndOutOfRangeReadings() {
        val selected = ThermalZonePolicy.select(
            listOf(
                ThermalZonePolicy.Zone("cpu", "broken"),
                ThermalZonePolicy.Zone("soc", "151000"),
                ThermalZonePolicy.Zone("battery", "-1000"),
                ThermalZonePolicy.Zone("skin", "70000")
            )
        )

        assertEquals(70, selected)
    }

    @Test fun returnsNullWhenEveryReadingIsInvalid() {
        val selected = ThermalZonePolicy.select(
            listOf(
                ThermalZonePolicy.Zone(null, null),
                ThermalZonePolicy.Zone("cpu", "151"),
                ThermalZonePolicy.Zone("soc", "-1")
            )
        )

        assertNull(selected)
    }
}
