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
            clocks = CarTelemetryStateReducer.TelemetryClocks(canEventMs = 20_000L, canSpeedEventMs = 20_000L, canRpmEventMs = 20_000L), timeoutMs = 10_000L)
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
            ),
            timeoutMs = 10_000L
        )
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.canSpeed)
        assertEquals(1_500, expired.rpm)
        assertEquals(22, expired.temperaturaExterior)
        assertFalse(expired.canTimedOut)
    }

    @Test
    fun stoppedVehicleSpeedIsAValidSnapshot() {
        val snapshot = CarTelemetryStateReducer.resolveSpeedSnapshot(
            state = stateWithDriveData().copy(canSpeed = 0),
            lastCanSpeedEventMs = 1_000L,
            nowMs = 2_000L
        )!!

        assertEquals(0, snapshot.speedKmh)
    }

    @Test
    fun missingVehicleSpeedHasNoSnapshot() {
        val snapshot = CarTelemetryStateReducer.resolveSpeedSnapshot(
            state = CarTelemetryManager.CarState(),
            lastCanSpeedEventMs = 1_000L,
            nowMs = 1_000L
        )

        assertEquals(null, snapshot)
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
            ),
            timeoutMs = 10_000L
        )

        assertFalse(retained.canTimedOut)
        assertEquals(1_500, retained.rpm)
        assertEquals(50, retained.canSpeed)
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
            ),
            timeoutMs = 10_000L
        )

        assertTrue(expired.canTimedOut)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.canSpeed)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.temperaturaExterior)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.rangeKm)
    }

    @Test
    fun validNegativeCanCoolantFallsBackUntilItsOwnSampleExpires() {
        val state = populatedState().copy(coolantTemp = 88)
        val fresh = CarTelemetryStateReducer.applyTimeouts(
            state = state,
            source = CarTelemetryManager.SOURCE_AUTOAI,
            nowMs = 10_000L,
            clocks = TelemetryClocks(
                canEventMs = 10_000L,
                canSpeedEventMs = 10_000L,
                canRpmEventMs = 10_000L,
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
    fun canCoolantAndIcarVoltageExpireByTheirOwnClocks() {
        val state = populatedState()
        val fresh = CarTelemetryStateReducer.applyTimeouts(
            state = state,
            source = CarTelemetryManager.SOURCE_AUTO,
            nowMs = 10_000L,
            clocks = TelemetryClocks(
                canEventMs = 10_000L,
                canSpeedEventMs = 10_000L,
                canRpmEventMs = 10_000L,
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
    fun fallbackSensorsAreGatedByConfiguredTelemetrySource() {
        val state = populatedState()
        val clocks = TelemetryClocks(
            canEventMs = 10_000L,
            canSpeedEventMs = 10_000L,
            canRpmEventMs = 10_000L,
        )
        val fallbacks = FallbackSensors(
            canCoolant = 85,
            canCoolantAtMs = 10_000L,
            icarBattery = 13.8f,
            icarBatteryAtMs = 10_000L
        )

        val autoAi = CarTelemetryStateReducer.applyTimeouts(
            state = state,
            source = CarTelemetryManager.SOURCE_AUTOAI,
            nowMs = 10_000L,
            clocks = clocks,
            timeoutMs = 5_000L,
            fallbacks = fallbacks
        )
        assertEquals(85, autoAi.coolantTemp)
        assertTrue(autoAi.batteryVoltage.isNaN())

        val icar = CarTelemetryStateReducer.applyTimeouts(
            state = state,
            source = CarTelemetryManager.SOURCE_ICAR,
            nowMs = 10_000L,
            clocks = clocks,
            timeoutMs = 5_000L,
            fallbacks = fallbacks
        )
        assertEquals(CarTelemetryManager.UNKNOWN_INT, icar.coolantTemp)
        assertEquals(13.8f, icar.batteryVoltage)
    }

    @Test
    fun displayAndTripSpeedUseSeparateFreshnessWindows() {
        val state = stateWithDriveData()
        assertEquals(50, CarTelemetryStateReducer.resolveSpeedSnapshot(state, 1_000L, 2_500L)?.speedKmh)
        assertEquals(null, CarTelemetryStateReducer.resolveSpeedSnapshot(state, 1_000L, 2_501L))
        assertEquals(1_000L, CarTelemetryStateReducer.resolveTripSpeedSnapshot(state, 1_000L, 6_000L)?.sampledAtMs)
        assertEquals(null, CarTelemetryStateReducer.resolveTripSpeedSnapshot(state, 1_000L, 6_001L))
    }

    private fun stateWithDriveData() = CarTelemetryManager.CarState(
        canRpm = 1_500,
        canSpeed = 50,
        canTimedOut = false,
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
        coolantTemp = 88,
        batteryVoltage = 14.2f,
    )
}
