package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.state.CarTelemetryStateReducer.TelemetryClocks
import com.ruben.launcherruby.hardware.canbus.state.CarTelemetryStateReducer.FallbackSensors
import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarTelemetryStateReducerTest {
    @Test fun freshDriveEventsDoNotKeepNativeAmbientAlive() {
        val result = CarTelemetryStateReducer.applyTimeouts(
            state = CarTelemetryManager.CarState(temperaturaExterior = 24, nativeAmbientAtMs = 1L, canTimedOut = false),
            source = CarTelemetryManager.SOURCE_AUTO, nowMs = 20_000L,
            clocks = CarTelemetryStateReducer.TelemetryClocks(canEventMs = 20_000L, canSpeedEventMs = 20_000L, canRpmEventMs = 20_000L, obdEventMs = 0L), timeoutMs = 10_000L)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, result.temperaturaExterior)
        assertEquals(0L, result.nativeAmbientAtMs)
    }

    @Test
    fun replayFreshnessUsesTheSampleTimeAndRejectsExpiredOrInvalidTimes() {
        assertFalse(CarTelemetryStateReducer.isFreshSample(1_000L, 60_000L, 10_000L))
        assertFalse(CarTelemetryStateReducer.isFreshSample(50_000L, 60_000L, 10_000L))
        assertTrue(CarTelemetryStateReducer.isFreshSample(50_001L, 60_000L, 10_000L))
        assertFalse(CarTelemetryStateReducer.isFreshSample(0L, 60_000L, 10_000L))
        assertFalse(CarTelemetryStateReducer.isFreshSample(60_001L, 60_000L, 10_000L))
    }

    @Test
    fun canSpeedExpiresWithoutExpiringLiveRpmOrOtherCanData() {
        val expired = CarTelemetryStateReducer.applyTimeouts(
            state = populatedState(),
            source = CarTelemetryManager.SOURCE_AUTOAI,
            nowMs = 20_000L,
            clocks = TelemetryClocks(
                canEventMs = 20_000L,
                canSpeedEventMs = 10_000L,
                canRpmEventMs = 20_000L,
                obdEventMs = 20_000L
            ),
            timeoutMs = 10_000L
        )
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.canSpeed)
        assertEquals(0, expired.velocidad)
        assertEquals(1_500, expired.rpm)
        assertEquals(22, expired.temperaturaExterior)
        assertFalse(expired.canTimedOut)
    }

    @Test
    fun autoPrefersLiveObdAndFallsBackToLiveCan() {
        val live = stateWithDriveData()
        val resolved = CarTelemetryStateReducer.resolvePriorities(live, CarTelemetryManager.SOURCE_AUTO)
        assertEquals(2_000, resolved.rpm)
        assertEquals(60, resolved.velocidad)
        assertFalse(resolved.timeout)

        val fallback = CarTelemetryStateReducer.resolvePriorities(
            live.copy(obdTimedOut = true),
            CarTelemetryManager.SOURCE_AUTO
        )
        assertEquals(1_500, fallback.rpm)
        assertEquals(50, fallback.velocidad)
        assertFalse(fallback.timeout)
    }

    @Test
    fun explicitSourcesUseOnlyTheirAllowedTelemetry() {
        val state = stateWithDriveData()
        val autoAi = CarTelemetryStateReducer.resolvePriorities(state, CarTelemetryManager.SOURCE_AUTOAI)
        assertEquals(1_500, autoAi.rpm)
        assertEquals(50, autoAi.velocidad)

        val torque = CarTelemetryStateReducer.resolvePriorities(
            state.copy(obdTimedOut = true),
            CarTelemetryManager.SOURCE_TORQUE
        )
        assertEquals(0, torque.rpm)
        assertEquals(0, torque.velocidad)
        assertTrue(torque.timeout)
    }

    @Test
    fun autoSpeedSnapshotCarriesTheSelectedObdTimestamp() {
        val snapshot = CarTelemetryStateReducer.resolveSpeedSnapshot(
            state = stateWithDriveData(),
            source = CarTelemetryManager.SOURCE_AUTO,
            lastCanSpeedEventMs = 1_000L,
            lastObdSpeedEventMs = 2_000L
        )!!

        assertEquals(60, snapshot.speedKmh)
        assertEquals(2_000L, snapshot.sampledAtMs)
    }

    @Test
    fun autoSpeedSnapshotFallsBackToCanTimestamp() {
        val snapshot = CarTelemetryStateReducer.resolveSpeedSnapshot(
            state = stateWithDriveData().copy(obdTimedOut = true),
            source = CarTelemetryManager.SOURCE_AUTO,
            lastCanSpeedEventMs = 1_000L,
            lastObdSpeedEventMs = 2_000L
        )!!

        assertEquals(50, snapshot.speedKmh)
        assertEquals(1_000L, snapshot.sampledAtMs)
    }

    @Test
    fun snapshotFallsBackToFreshCanBeforeChoosingAStaleObdPriority() {
        val snapshot = CarTelemetryStateReducer.resolveSpeedSnapshot(
            state = stateWithDriveData(), source = CarTelemetryManager.SOURCE_AUTO,
            lastCanSpeedEventMs = 9_000L, lastObdSpeedEventMs = 1_000L, nowMs = 10_000L
        )!!
        assertEquals(50, snapshot.speedKmh)
        assertEquals(9_000L, snapshot.sampledAtMs)
    }

    @Test
    fun tripUsesFreshCanSpeedWhenObdSpeedHasStoppedArriving() {
        val snapshot = CarTelemetryStateReducer.resolveTripSpeedSnapshot(
            state = stateWithDriveData(),
            source = CarTelemetryManager.SOURCE_AUTO,
            lastCanSpeedEventMs = 9_000L,
            lastObdSpeedEventMs = 1_000L,
            nowMs = 10_000L
        )!!

        assertEquals(50, snapshot.speedKmh)
        assertEquals(9_000L, snapshot.sampledAtMs)
    }

    @Test
    fun tripKeepsObdPriorityWhileBothSpeedSourcesAreFresh() {
        val snapshot = CarTelemetryStateReducer.resolveTripSpeedSnapshot(
            state = stateWithDriveData(),
            source = CarTelemetryManager.SOURCE_AUTO,
            lastCanSpeedEventMs = 9_000L,
            lastObdSpeedEventMs = 9_500L,
            nowMs = 10_000L
        )!!

        assertEquals(60, snapshot.speedKmh)
        assertEquals(9_500L, snapshot.sampledAtMs)
    }

    @Test
    fun tripRejectsBothSpeedSourcesWhenNeitherHasARecentSample() {
        val snapshot = CarTelemetryStateReducer.resolveTripSpeedSnapshot(
            state = stateWithDriveData(),
            source = CarTelemetryManager.SOURCE_AUTO,
            lastCanSpeedEventMs = 1_000L,
            lastObdSpeedEventMs = 2_000L,
            nowMs = 10_000L
        )

        assertEquals(null, snapshot)
    }

    @Test
    fun stoppedVehicleSpeedIsAValidSnapshot() {
        val snapshot = CarTelemetryStateReducer.resolveSpeedSnapshot(
            state = stateWithDriveData().copy(obdSpeed = 0),
            source = CarTelemetryManager.SOURCE_AUTO,
            lastCanSpeedEventMs = 1_000L,
            lastObdSpeedEventMs = 2_000L
        )!!

        assertEquals(0, snapshot.speedKmh)
    }

    @Test
    fun missingVehicleSpeedHasNoSnapshot() {
        val snapshot = CarTelemetryStateReducer.resolveSpeedSnapshot(
            state = CarTelemetryManager.CarState(),
            source = CarTelemetryManager.SOURCE_AUTO,
            lastCanSpeedEventMs = 1_000L,
            lastObdSpeedEventMs = 1_000L
        )

        assertEquals(null, snapshot)
    }

    @Test
    fun obdSpeedExpiresWhileOtherObdPidsRemainLive() {
        val expired = CarTelemetryStateReducer.applyTimeouts(
            state = populatedState(),
            source = CarTelemetryManager.SOURCE_AUTO,
            nowMs = 10_000L,
            clocks = TelemetryClocks(
                canEventMs = 10_000L,
                canSpeedEventMs = 10_000L,
                canRpmEventMs = 10_000L,
                obdEventMs = 10_000L,
                obdSpeedEventMs = 0L
            ),
            timeoutMs = 10_000L
        )

        assertFalse(expired.obdTimedOut)
        assertEquals(2_000, expired.obdRpm)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.obdSpeed)
        assertEquals(50, expired.velocidad)
    }

    @Test
    fun mappedObdPidDoesNotKeepOtherMappedSignalsFresh() {
        val expired = CarTelemetryStateReducer.applyTimeouts(
            state = populatedState().copy(turboBoost = 1.2f, engineLoad = 42f),
            source = CarTelemetryManager.SOURCE_AUTO,
            nowMs = 10_000L,
            clocks = TelemetryClocks(
                canEventMs = 10_000L,
                canSpeedEventMs = 10_000L,
                canRpmEventMs = 10_000L,
                obdEventMs = 10_000L,
                obdSpeedEventMs = 10_000L,
                obdSignalTimes = mapOf("LOAD" to 10_000L, "BOOST" to 1_000L)
            ),
            timeoutMs = 5_000L
        )
        assertEquals(42f, expired.engineLoad)
        assertTrue(expired.turboBoost.isNaN())
    }

    @Test fun staleSharedObdMetricsUseFreshFallbackOrBecomeUnknown() {
        val args = mapOf("RPM" to 10_000L, "COOLANT" to 1_000L, "VOLTAGE" to 1_000L)
        val fallback = CarTelemetryStateReducer.applyTimeouts(
            state = populatedState(),
            source = CarTelemetryManager.SOURCE_AUTO,
            nowMs = 10_000L,
            clocks = TelemetryClocks(
                canEventMs = 10_000L,
                canSpeedEventMs = 10_000L,
                canRpmEventMs = 10_000L,
                obdEventMs = 10_000L,
                obdSignalTimes = args
            ),
            timeoutMs = 5_000L,
            fallbacks = FallbackSensors(
                canCoolant = 71,
                canCoolantAtMs = 10_000L,
                icarBattery = 14.1f,
                icarBatteryAtMs = 10_000L
            )
        )
        assertEquals(71, fallback.coolantTemp); assertEquals(14.1f, fallback.batteryVoltage)
        val unknown = CarTelemetryStateReducer.applyTimeouts(
            state = populatedState(),
            source = CarTelemetryManager.SOURCE_AUTO,
            nowMs = 10_000L,
            clocks = TelemetryClocks(
                canEventMs = 10_000L,
                canSpeedEventMs = 10_000L,
                canRpmEventMs = 10_000L,
                obdEventMs = 10_000L,
                obdSignalTimes = args
            ),
            timeoutMs = 5_000L
        )
        assertEquals(CarTelemetryManager.UNKNOWN_INT, unknown.coolantTemp); assertTrue(unknown.batteryVoltage.isNaN())
    }

    @Test
    fun globalObdTimeoutKeepsOnlyEnabledFreshSharedFallbacks() {
        val state = populatedState().copy(obdTimedOut = false)
        val autoAi = CarTelemetryStateReducer.applyTimeouts(
            state = state,
            source = CarTelemetryManager.SOURCE_AUTOAI,
            nowMs = 10_000L,
            clocks = TelemetryClocks(
                canEventMs = 10_000L,
                canSpeedEventMs = 10_000L,
                canRpmEventMs = 10_000L,
                obdEventMs = 0L
            ),
            timeoutMs = 5_000L,
            fallbacks = FallbackSensors(
                canCoolant = 72,
                canCoolantAtMs = 10_000L,
                icarBattery = 14f,
                icarBatteryAtMs = 10_000L
            )
        )
        assertEquals(72, autoAi.coolantTemp); assertTrue(autoAi.batteryVoltage.isNaN())
        val torque = CarTelemetryStateReducer.applyTimeouts(
            state = state,
            source = CarTelemetryManager.SOURCE_TORQUE,
            nowMs = 10_000L,
            clocks = TelemetryClocks(
                canEventMs = 10_000L,
                canSpeedEventMs = 10_000L,
                canRpmEventMs = 10_000L,
                obdEventMs = 0L
            ),
            timeoutMs = 5_000L,
            fallbacks = FallbackSensors(
                canCoolant = 72,
                canCoolantAtMs = 10_000L,
                icarBattery = 14f,
                icarBatteryAtMs = 10_000L
            )
        )
        assertEquals(CarTelemetryManager.UNKNOWN_INT, torque.coolantTemp); assertTrue(torque.batteryVoltage.isNaN())
    }

    @Test
    fun canTimeoutTriggersExactlyAtThresholdAndClearsCanFields() {
        val state = populatedState()
        val before = CarTelemetryStateReducer.applyTimeouts(
            state = state,
            source = CarTelemetryManager.SOURCE_AUTO,
            nowMs = 9_999L,
            clocks = TelemetryClocks(
                canEventMs = 0L,
                canSpeedEventMs = 9_999L,
                canRpmEventMs = 9_999L,
                obdEventMs = 9_999L
            ),
            timeoutMs = 10_000L
        )
        assertFalse(before.canTimedOut)

        val expired = CarTelemetryStateReducer.applyTimeouts(
            state = state,
            source = CarTelemetryManager.SOURCE_AUTO,
            nowMs = 10_000L,
            clocks = TelemetryClocks(
                canEventMs = 0L,
                canSpeedEventMs = 10_000L,
                canRpmEventMs = 10_000L,
                obdEventMs = 10_000L
            ),
            timeoutMs = 10_000L
        )
        assertTrue(expired.canTimedOut)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.canRpm)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.canSpeed)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.lucesEncendidas)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.doorMask)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.lightMask)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.temperaturaExterior)
        assertTrue(expired.tempHvacConductor.isNaN())
    }

    @Test
    fun driveTimeoutClearsOnlyCanDriveValues() {
        val state = populatedState()
        val expired = CarTelemetryStateReducer.applyTimeouts(
            state = state,
            source = CarTelemetryManager.SOURCE_AUTOAI,
            nowMs = 10_000L,
            clocks = TelemetryClocks(
                canEventMs = 10_000L,
                canSpeedEventMs = 0L,
                canRpmEventMs = 0L,
                obdEventMs = 10_000L
            ),
            timeoutMs = 10_000L
        )
        assertFalse(expired.canTimedOut)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.canRpm)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.canSpeed)
        assertEquals(1, expired.lucesEncendidas)
        assertEquals(22, expired.temperaturaExterior)
    }

    @Test
    fun obdTimeoutClearsObdMetricsAndReevaluatesPriority() {
        val state = populatedState().copy(throttlePosition = 37f, mapPressure = 112f)
        val expired = CarTelemetryStateReducer.applyTimeouts(
            state = state,
            source = CarTelemetryManager.SOURCE_AUTO,
            nowMs = 10_000L,
            clocks = TelemetryClocks(
                canEventMs = 10_000L,
                canSpeedEventMs = 10_000L,
                canRpmEventMs = 10_000L,
                obdEventMs = 0L
            ),
            timeoutMs = 10_000L
        )
        assertTrue(expired.obdTimedOut)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.obdRpm)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.obdSpeed)
        assertTrue(expired.turboBoost.isNaN())
        assertTrue(expired.engineLoad.isNaN())
        assertTrue(expired.throttlePosition.isNaN())
        assertTrue(expired.mapPressure.isNaN())
        assertTrue(expired.batteryVoltage.isNaN())
        assertTrue(expired.instantConsumption.isNaN())
        assertEquals(1_500, expired.rpm)
        assertEquals(50, expired.velocidad)
    }

    @Test
    fun resumeFreshnessKeepsRetainedSourcesAliveUntilTheTimeoutBoundary() {
        val state = populatedState()

        val retained = CarTelemetryStateReducer.applyTimeouts(
            state = state,
            source = CarTelemetryManager.SOURCE_AUTO,
            nowMs = 19_999L,
            clocks = TelemetryClocks(
                canEventMs = 10_000L,
                canSpeedEventMs = 10_000L,
                canRpmEventMs = 10_000L,
                obdEventMs = 10_000L,
                obdSpeedEventMs = 10_000L
            ),
            timeoutMs = 10_000L
        )

        assertFalse(retained.canTimedOut)
        assertFalse(retained.obdTimedOut)
        assertEquals(2_000, retained.rpm)
        assertEquals(60, retained.velocidad)
        assertEquals(22, retained.temperaturaExterior)
        assertEquals(700, retained.rangeKm)
    }

    @Test
    fun resumeFreshnessExpiresStaleDriveDataBeforeTheWatchdogInterval() {
        val state = populatedState()

        val expired = CarTelemetryStateReducer.applyTimeouts(
            state = state,
            source = CarTelemetryManager.SOURCE_AUTO,
            nowMs = 20_000L,
            clocks = TelemetryClocks(
                canEventMs = 10_000L,
                canSpeedEventMs = 10_000L,
                canRpmEventMs = 10_000L,
                obdEventMs = 10_000L,
                obdSpeedEventMs = 10_000L
            ),
            timeoutMs = 10_000L
        )

        assertTrue(expired.canTimedOut)
        assertTrue(expired.obdTimedOut)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.canSpeed)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.obdSpeed)
        assertEquals(0, expired.velocidad)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.temperaturaExterior)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.rangeKm)
    }

    @Test
    fun validNegativeCanCoolantFallsBackUntilItsOwnSampleExpires() {
        val state = populatedState().copy(coolantTemp = 88, obdTimedOut = true)
        val fresh = CarTelemetryStateReducer.applyTimeouts(
            state = state,
            source = CarTelemetryManager.SOURCE_AUTOAI,
            nowMs = 10_000L,
            clocks = TelemetryClocks(
                canEventMs = 10_000L,
                canSpeedEventMs = 10_000L,
                canRpmEventMs = 10_000L,
                obdEventMs = 0L
            ),
            timeoutMs = 5_000L,
            fallbacks = FallbackSensors(
                canCoolant = -5,
                canCoolantAtMs = 10_000L
            )
        )
        assertEquals(-5, fresh.coolantTemp)
        val expired = CarTelemetryStateReducer.applyTimeouts(
            state = fresh,
            source = CarTelemetryManager.SOURCE_AUTOAI,
            nowMs = 16_000L,
            clocks = TelemetryClocks(
                canEventMs = 16_000L,
                canSpeedEventMs = 16_000L,
                canRpmEventMs = 16_000L,
                obdEventMs = 0L
            ),
            timeoutMs = 5_000L,
            fallbacks = FallbackSensors(
                canCoolant = -5,
                canCoolantAtMs = 10_000L
            )
        )
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.coolantTemp)
    }

    @Test
    fun noObdHistoryStillExpiresSharedFallbacksByTheirOwnClocks() {
        val state = populatedState().copy(obdTimedOut = true)
        val fresh = CarTelemetryStateReducer.applyTimeouts(
            state = state,
            source = CarTelemetryManager.SOURCE_AUTO,
            nowMs = 10_000L,
            clocks = TelemetryClocks(
                canEventMs = 10_000L,
                canSpeedEventMs = 10_000L,
                canRpmEventMs = 10_000L,
                obdEventMs = 10_000L
            ),
            timeoutMs = 5_000L,
            fallbacks = FallbackSensors(
                canCoolant = 70,
                canCoolantAtMs = 10_000L,
                icarBattery = 14.1f,
                icarBatteryAtMs = 10_000L
            )
        )
        assertEquals(70, fresh.coolantTemp)
        assertEquals(14.1f, fresh.batteryVoltage)
        val expired = CarTelemetryStateReducer.applyTimeouts(
            state = fresh,
            source = CarTelemetryManager.SOURCE_AUTO,
            nowMs = 16_000L,
            clocks = TelemetryClocks(
                canEventMs = 16_000L,
                canSpeedEventMs = 16_000L,
                canRpmEventMs = 16_000L,
                obdEventMs = 16_000L
            ),
            timeoutMs = 5_000L,
            fallbacks = FallbackSensors(
                canCoolant = 70,
                canCoolantAtMs = 10_000L,
                icarBattery = 14.1f,
                icarBatteryAtMs = 10_000L
            )
        )
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.coolantTemp)
        assertTrue(expired.batteryVoltage.isNaN())
    }

    @Test
    fun explicitSourcesIgnoreOldTorqueSharedPidClocks() {
        val state = populatedState().copy(obdTimedOut = false)
        val clocks = mapOf("COOLANT" to 10_000L, "VOLTAGE" to 10_000L)
        val autoAi = CarTelemetryStateReducer.applyTimeouts(
            state = state,
            source = CarTelemetryManager.SOURCE_AUTOAI,
            nowMs = 10_000L,
            clocks = TelemetryClocks(
                canEventMs = 10_000L,
                canSpeedEventMs = 10_000L,
                canRpmEventMs = 10_000L,
                obdEventMs = 10_000L,
                obdSignalTimes = clocks
            ),
            timeoutMs = 5_000L,
            fallbacks = FallbackSensors(
                canCoolant = 72,
                canCoolantAtMs = 10_000L,
                icarBattery = 14f,
                icarBatteryAtMs = 10_000L
            )
        )
        assertEquals(72, autoAi.coolantTemp)
        assertTrue(autoAi.batteryVoltage.isNaN())
        val icar = CarTelemetryStateReducer.applyTimeouts(
            state = state,
            source = CarTelemetryManager.SOURCE_ICAR,
            nowMs = 10_000L,
            clocks = TelemetryClocks(
                canEventMs = 10_000L,
                canSpeedEventMs = 10_000L,
                canRpmEventMs = 10_000L,
                obdEventMs = 10_000L,
                obdSignalTimes = clocks
            ),
            timeoutMs = 5_000L,
            fallbacks = FallbackSensors(
                canCoolant = 72,
                canCoolantAtMs = 10_000L,
                icarBattery = 14f,
                icarBatteryAtMs = 10_000L
            )
        )
        assertEquals(CarTelemetryManager.UNKNOWN_INT, icar.coolantTemp)
        assertEquals(14f, icar.batteryVoltage)
    }

    private fun stateWithDriveData() = CarTelemetryManager.CarState(
        canRpm = 1_500,
        canSpeed = 50,
        obdRpm = 2_000,
        obdSpeed = 60,
        canTimedOut = false,
        obdTimedOut = false
    )

    private fun populatedState() = stateWithDriveData().copy(
        lucesEncendidas = 1,
        lucesLargasActivas = 1,
        frenoActivo = 1,
        temperaturaExterior = 22,
        puertaAbierta = 1,
        doorMask = 1,
        lightMask = 1,
        rangeKm = 700,
        tempHvacConductor = 21.5f,
        turboBoost = 1.2f,
        engineLoad = 42f,
        coolantTemp = 88,
        batteryVoltage = 14.2f,
        intakeTemp = 30,
        oilTemp = 90,
        instantConsumption = 5.5f,
        avgConsumption = 6.0f
    )
}
