package com.ruben.launcherruby.hardware.canbus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CanDiagnosticDataTest {

    @Test
    fun `partial dashboard update preserves known supported values`() {
        val previous = DashboardDiagnosticData(
            gear = 3,
            tripOneKm = 321,
            rangeKm = 740,
            averageFuel = 5.4f,
            instantaneousFuel = 4.8f,
            ambientStored = 73f
        )

        val merged = previous.merge(
            DashboardDiagnosticData(instantaneousFuel = 3.1f)
        )

        assertEquals(3, merged.gear)
        assertEquals(321, merged.tripOneKm)
        assertEquals(740, merged.rangeKm)
        assertEquals(5.4f, merged.averageFuel)
        assertEquals(3.1f, merged.instantaneousFuel)
        assertEquals(73f, merged.ambientStored)
    }

    @Test
    fun `trip log contains only supported PSA fields`() {
        val log = DashboardDiagnosticData(
            gear = 1,
            tripOneKm = 9999,
            rangeKm = 740,
            averageFuel = 5.4f,
            instantaneousFuel = 4.8f,
            ambientStored = 73f
        ).toTripLog()

        assertEquals(
            "gear=R trip1Km=9999 rangeKm=740 avgFuel=5.4 instFuel=4.8 ambientC=33.0",
            log
        )
        assertFalse(log.contains("rpm="))
        assertFalse(log.contains("speed="))
        assertFalse(log.contains(Int.MIN_VALUE.toString()))
    }

    @Test
    fun `Jancar status omits unavailable telemetry and masks`() {
        val log = JancarStatusDiagnosticData(
            powerStatus = 0,
            accOn = false,
            fastReverse = false,
            ccdStatus = 1,
            handbrakeStatus = 0
        ).toStatusLog()

        assertEquals(
            "power=0 acc=false fastReverse=false ccd=1 handbrake=0",
            log
        )
        assertFalse(log.contains("rpm"))
        assertFalse(log.contains("speed"))
        assertFalse(log.contains("door"))
        assertFalse(log.contains("light"))
    }

    @Test
    fun `steering quantization suppresses insignificant movement`() {
        assertEquals(-525, quantizeSteeringAngle(-510))
        assertEquals(-525, quantizeSteeringAngle(-501))
        assertEquals(150, quantizeSteeringAngle(161))
        assertEquals(0, quantizeSteeringAngle(1))
    }

    @Test
    fun `HVAC log renders populated OEM fields and hides sentinels`() {
        val log = HvacDiagnosticData(
            power = 1,
            ac = 1,
            maxAc = 0,
            recirculation = 1,
            autoRecirculation = 0,
            dual = 1,
            frontDemist = 0,
            rearDemist = 1,
            leftTemp = 21.5f,
            rightTemp = 22f,
            fanLevel = 3,
            airflowMode = 6,
            outsideTemp = Float.NaN
        ).toLog()

        assertEquals(
            "power=1 ac=1 maxAc=0 recirc=1 autoRecirc=0 dual=1 " +
                "frontDemist=0 rearDemist=1 leftC=21.5 rightC=22.0 fan=3 airflow=6 outsideC=--",
            log
        )
        assertFalse(log.contains(Int.MIN_VALUE.toString()))
    }

    @Test
    fun `title only alarm groups are not logged`() {
        val groups = listOf(
            AlarmDiagnosticGroup(
                groupId = 0,
                entries = listOf(AlarmDiagnosticEntry(title = true, text = "Avisos"))
            )
        )

        assertNull(groups.toAlertLog())
    }

    @Test
    fun `active PSA alarm groups produce stable readable output`() {
        val groups = listOf(
            AlarmDiagnosticGroup(
                groupId = 0,
                entries = listOf(
                    AlarmDiagnosticEntry(title = true, text = "Avisos"),
                    AlarmDiagnosticEntry(title = false, text = "Nivel de combustible bajo")
                )
            )
        )

        val log = groups.toAlertLog()

        assertEquals("group=warnings title=Avisos items=Nivel_de_combustible_bajo", log)
        assertEquals(log, groups.toAlertLog())
    }

    @Test
    fun `alarm count bounds reject corrupt parcel sizes`() {
        assertTrue(isValidAlarmGroupCount(3))
        assertFalse(isValidAlarmGroupCount(-1))
        assertFalse(isValidAlarmGroupCount(9))
        assertTrue(isValidAlarmEntryCount(64))
        assertFalse(isValidAlarmEntryCount(65))
    }
}
