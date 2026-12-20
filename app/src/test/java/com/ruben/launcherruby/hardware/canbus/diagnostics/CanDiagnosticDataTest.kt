package com.ruben.launcherruby.hardware.canbus.diagnostics

import com.ruben.launcherruby.hardware.canbus.JancarCanBoxConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class CanDiagnosticDataTest {
    @Test fun `signal report distinguishes a valid zero from unknown and states the delivery clock`() {
        val lines = signalDiagnosticLines(
            com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient.NativeCanState(
                speed = 0, lastDashboardAtMs = 200L, lastSpeedAtMs = 200L
            ),
            com.ruben.launcherruby.hardware.canbus.client.JancarCarServiceClient.CarServiceState(
                steeringAngle = -120, batteryVoltage = Float.NaN
            ),
            300L
        )
        assertTrue(lines[0].contains("deliveryAgeMs=100 speedKmh=0 speedAgeMs=100 rpm=-- rpmAgeMs=--"))
        assertTrue(lines[0].contains("valueValidation=unvalidated"))
        assertTrue(lines[0].contains("timestampScope=oem_delivery"))
        assertTrue(lines[1].contains("steering=-120"))
        assertFalse(lines.joinToString().contains(Int.MIN_VALUE.toString()))
    }

    @Test fun `fuel continuity reports observed repetition without claiming ECU age`() {
        val state = com.ruben.launcherruby.hardware.canbus.client.JancarCanBusClient.NativeCanState(
            fuelValueChangedAtMs = 1000L, repeatedFuelCallbacks = 40
        )
        assertEquals("fuelUnchangedForMs=4000 fuelRepeatedCallbacks=40", fuelContinuityLog(state, 5000L))
        assertTrue(fuelContinuityLog(state.copy(fuelValueChangedAtMs = 0L), 5000L).contains("fuelUnchangedForMs=--"))
    }

    @Test fun `fuel metadata distinguishes decoder units from physical validation and source time`() {
        val log = fuelContractLog("L/100km")
        assertTrue(log.contains("fuelUnit=L/100km"))
        assertTrue(log.contains("fuelConversion=none"))
        assertTrue(log.contains("fuelValidation=unvalidated"))
        assertTrue(log.contains("fuelTimestamp=dashboard_delivery"))
        assertTrue(fuelContractLog("unknown").contains("fuelUnit=unknown"))
    }

    @Test
    fun `trip state keeps distance and ambient without unsupported gear or average fuel`() {
        val original = DashboardDiagnosticData(tripOneKm = 321, rangeKm = 740, ambientStored = 73f)
        assertEquals("trip1Km=321 rangeKm=740 ambientC=33.0", original.toTripLog())
        assertNotEquals(original.toTripLog(), original.copy(rangeKm = 741).toTripLog())
    }

    @Test
    fun `fuel sample gate emits immediately then at most once per second with gaps and counts`() {
        val gate = FuelSampleDiagnosticGate()

        val first = gate.evaluate(1_000L)
        assertTrue(first.shouldLog)
        assertEquals(0L, first.sampleGapMs)
        assertEquals(0, first.callbacksSuppressed)

        assertFalse(gate.evaluate(1_100L).shouldLog)
        assertFalse(gate.evaluate(1_900L).shouldLog)

        val next = gate.evaluate(2_250L)
        assertTrue(next.shouldLog)
        assertEquals(1_250L, next.sampleGapMs)
        assertEquals(2, next.callbacksSuppressed)

        gate.reset()
        val firstInNextSession = gate.evaluate(5_000L)
        assertTrue(firstInNextSession.shouldLog)
        assertEquals(0L, firstInNextSession.sampleGapMs)
        assertEquals(0, firstInNextSession.callbacksSuppressed)
    }

    @Test
    fun `battery voltage log is quantized and locale independent`() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale("es", "ES"))
        try {
            assertEquals("12.5V", 12.54f.asBatteryVoltageLogValue())
            assertEquals("--", Float.NaN.asBatteryVoltageLogValue())
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun `partial dashboard update preserves known values without inventing unsupported telemetry`() {
        val previous = DashboardDiagnosticData(tripOneKm = 9999, rangeKm = 740, ambientStored = 73f)
        val merged = previous.merge(UNKNOWN_INT, 720, Float.NaN)
        assertEquals(9999, merged.tripOneKm)
        assertEquals(720, merged.rangeKm)
        assertEquals(73f, merged.ambientStored)
        assertEquals("trip1Km=9999 rangeKm=720 ambientC=33.0", merged.toTripLog())
        assertEquals("trip1Km=-- rangeKm=-- ambientC=--", DashboardDiagnosticData().toTripLog())
    }

    @Test
    fun `identical dashboard frames reuse their diagnostic data and formatted text`() {
        val current = DashboardDiagnosticData(tripOneKm = 9999, rangeKm = 740, ambientStored = 73f)
        val line = current.toTripLog()
        val same = current.merge(9999, 740, 73f)
        assertSame(current, same)
        assertSame(line, same.toTripLog())
        assertSame(current, current.merge(UNKNOWN_INT, UNKNOWN_INT, Float.NaN))
        assertTrue(current.merge(9999, 741, 73f).toTripLog().contains("rangeKm=741"))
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
    fun `C4L 2010-2012 Raise calibration removes OEM two degree offset`() {
        val calibration = PsaHvacSetpointCalibration.from(
            JancarCanBoxConfig(
                brand = "Citroen",
                model = "C4L",
                year = "2010~2012",
                canbox = "Raise"
            )
        )

        assertEquals(18f, calibration.resolve(20f, 0, 14f, 32f).celsius)
        assertEquals(18.5f, calibration.resolve(20.5f, 0, 14f, 32f).celsius)
    }

    @Test
    fun `HVAC calibration is disabled for other CAN profiles`() {
        val calibration = PsaHvacSetpointCalibration.from(
            JancarCanBoxConfig(
                brand = "Citroen",
                model = "C4",
                year = "2015~Now",
                canbox = "Raise"
            )
        )

        assertEquals(20f, calibration.resolve(20f, 0, 14f, 32f).celsius)
    }

    @Test
    fun `HVAC calibration preserves unknown temperature`() {
        val calibration = PsaHvacSetpointCalibration.from(
            JancarCanBoxConfig(
                brand = "Citroen",
                model = "C4L",
                year = "2010~2012",
                canbox = "Raise"
            )
        )

        assertTrue(calibration.resolve(Float.NaN, 0, 14f, 32f).celsius.isNaN())
        assertTrue(calibration.resolve(-2.1474836E9f, 0, 14f, 32f).celsius.isNaN())
    }

    @Test fun `PSA HVAC extremes must not become calibrated Celsius or RearDisplay sentinels`() {
        val calibration = PsaHvacSetpointCalibration.from(
            JancarCanBoxConfig(brand = "Citroen", model = "C4L", year = "2010~2012", canbox = "Raise")
        )
        assertTrue(calibration.resolve(0f, 0, 14f, 32f).celsius.isNaN())
        assertTrue(calibration.resolve(127.5f, 0, 14f, 32f).celsius.isNaN())
        assertEquals(HvacSetpoint.Limit.LO, calibration.resolve(0f, 0, 14f, 32f).limit)
        assertEquals(HvacSetpoint.Limit.HI, calibration.resolve(127.5f, 0, 14f, 32f).limit)
        assertEquals(HvacSetpoint.Limit.LO, calibration.resolve(-2f, 0, 14f, 32f).limit)
        assertEquals(HvacSetpoint.Limit.LO, calibration.resolve(13.5f, 0, 14f, 32f).limit)
        assertEquals(HvacSetpoint.Limit.HI, calibration.resolve(32.5f, 0, 14f, 32f).limit)
        assertEquals(12f, calibration.resolve(14f, 0, 14f, 32f).celsius)
        assertEquals(30f, calibration.resolve(32f, 0, 14f, 32f).celsius)
    }

    @Test fun `HVAC Fahrenheit is converted before applying the Celsius calibration`() {
        val calibration = PsaHvacSetpointCalibration.from(
            JancarCanBoxConfig(brand = "Citroen", model = "C4L", year = "2010~2012", canbox = "Raise")
        )
        assertEquals(18f, calibration.resolve(68f, 1, 57.2f, 89.6f).celsius, 0.001f)
        assertEquals(HvacSetpoint.Limit.LO, calibration.resolve(32f, 1, 57.2f, 89.6f).limit)
        assertEquals(HvacSetpoint.Limit.HI, calibration.resolve(261.5f, 1, 57.2f, 89.6f).limit)
    }

    @Test fun `HVAC missing units bounds and nonfinite values stay unknown`() {
        val calibration = PsaHvacSetpointCalibration.from(JancarCanBoxConfig())
        val unknown = HvacSetpoint()
        assertEquals(unknown, calibration.resolve(20f, 2, 14f, 32f))
        assertEquals(unknown, calibration.resolve(20f, Int.MIN_VALUE, 14f, 32f))
        assertEquals(unknown, calibration.resolve(20f, 0, Float.NaN, 32f))
        assertEquals(unknown, calibration.resolve(20f, 0, Int.MIN_VALUE.toFloat(), 32f))
        assertEquals(unknown, calibration.resolve(20f, 0, 32f, 14f))
        assertEquals(unknown, calibration.resolve(Float.POSITIVE_INFINITY, 0, 14f, 32f))
        assertEquals(unknown, calibration.resolve(Float.NaN, 0, 14f, 32f))
        assertEquals("--", unknown.toLog())
        assertTrue(HvacDiagnosticData(outsideTemp = -2f).toLog().contains("outsideC=-2.0"))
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
            leftTemp = HvacSetpoint(19.5f),
            rightTemp = HvacSetpoint(20f),
            oemLeftTemp = 21.5f,
            oemRightTemp = 22f,
            fanLevel = 3,
            airflowMode = 6,
            outsideTemp = Float.NaN
        ).toLog()

        assertEquals(
            "power=1 ac=1 maxAc=0 recirc=1 autoRecirc=0 dual=1 " +
                "frontDemist=0 rearDemist=1 leftC=19.5 rightC=20.0 " +
                "oemLeft=21.5 oemRight=22.0 leftUnit=-- rightUnit=-- leftMin=-- leftMax=-- rightMin=-- rightMax=-- fan=3 airflow=6 outsideC=--",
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
                    AlarmDiagnosticEntry(title = false, text = "Nivel de combustible bajo"),
                    AlarmDiagnosticEntry(title = false, text = " Nivel de combustible bajo "),
                    AlarmDiagnosticEntry(title = false, text = "Fallo motor")
                )
            )
        )

        val log = groups.toAlertLog()

        assertEquals("group=warnings title=Avisos items=Nivel_de_combustible_bajo+Fallo_motor", log)
        assertEquals(log, groups.toAlertLog())
    }

    @Test
    fun `active PSA alarm groups deduplicate equivalent tokens and escape delimiters`() {
        val groups = listOf(
            AlarmDiagnosticGroup(
                groupId = 0,
                entries = listOf(
                    AlarmDiagnosticEntry(title = true, text = "Avisos"),
                    AlarmDiagnosticEntry(title = false, text = "Fallo  motor"),
                    AlarmDiagnosticEntry(title = false, text = " Fallo motor "),
                    AlarmDiagnosticEntry(title = false, text = "A+B=C|D")
                )
            )
        )

        assertEquals("group=warnings title=Avisos items=Fallo_motor+A_B_C_D", groups.toAlertLog())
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
