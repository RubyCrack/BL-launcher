package com.ruben.launcherruby.hardware.canbus.state

import com.ruben.launcherruby.hardware.canbus.CarTelemetryManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CarTelemetryStateReducerTest {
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
            state = populatedState(), source = CarTelemetryManager.SOURCE_AUTOAI,
            nowMs = 20_000L, lastCanEventMs = 20_000L,
            lastCanDriveEventMs = 20_000L, lastCanSpeedEventMs = 10_000L,
            lastObdEventMs = 20_000L, timeoutMs = 10_000L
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
            lastCanEventMs = 10_000L,
            lastCanDriveEventMs = 10_000L,
            lastCanSpeedEventMs = 10_000L,
            lastObdEventMs = 10_000L,
            timeoutMs = 10_000L,
            lastObdSpeedEventMs = 0L
        )

        assertFalse(expired.obdTimedOut)
        assertEquals(2_000, expired.obdRpm)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.obdSpeed)
        assertEquals(50, expired.velocidad)
    }

    @Test
    fun canTimeoutTriggersExactlyAtThresholdAndClearsCanFields() {
        val state = populatedState()
        val before = CarTelemetryStateReducer.applyTimeouts(
            state, CarTelemetryManager.SOURCE_AUTO, 9_999L, 0L, 9_999L, 9_999L, 10_000L, 9_999L
        )
        assertFalse(before.canTimedOut)

        val expired = CarTelemetryStateReducer.applyTimeouts(
            state, CarTelemetryManager.SOURCE_AUTO, 10_000L, 0L, 10_000L, 10_000L, 10_000L, 10_000L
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
            state, CarTelemetryManager.SOURCE_AUTOAI, 10_000L, 10_000L, 0L, 10_000L, 10_000L, 0L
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
            state, CarTelemetryManager.SOURCE_AUTO, 10_000L, 10_000L, 10_000L, 0L, 10_000L, 10_000L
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
            lastCanEventMs = 10_000L,
            lastCanDriveEventMs = 10_000L,
            lastCanSpeedEventMs = 10_000L,
            lastObdEventMs = 10_000L,
            timeoutMs = 10_000L,
            lastObdSpeedEventMs = 10_000L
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
            lastCanEventMs = 10_000L,
            lastCanDriveEventMs = 10_000L,
            lastCanSpeedEventMs = 10_000L,
            lastObdEventMs = 10_000L,
            timeoutMs = 10_000L,
            lastObdSpeedEventMs = 10_000L
        )

        assertTrue(expired.canTimedOut)
        assertTrue(expired.obdTimedOut)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.canSpeed)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.obdSpeed)
        assertEquals(0, expired.velocidad)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.temperaturaExterior)
        assertEquals(CarTelemetryManager.UNKNOWN_INT, expired.rangeKm)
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
