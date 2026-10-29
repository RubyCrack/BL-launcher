package com.ruben.launcherruby.ui.home.map

import android.app.Application
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.os.Looper
import android.os.SystemClock
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import kotlinx.coroutines.flow.MutableStateFlow
import com.ruben.launcherruby.features.maps.MapSafetyState
import com.ruben.launcherruby.ui.home.telemetry.HomeTelemetryCoordinator
import com.ruben.launcherruby.features.maps.radar.RadarRecord
import com.ruben.launcherruby.features.maps.radar.RadarRuntimeStatus
import com.ruben.launcherruby.features.maps.radar.RadarSelection
import java.time.Duration
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class HomeRadarPositionFreshnessTest {
    @Test fun delayedAcceptedPositionOnlyKeepsItsRemainingLifetime() {
        val fixture = Fixture()
        try {
            fixture.emit(5f, ageMs = 14_000L)
            assertTrue(MapSafetyState.state.value.radarPositionFresh)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_002))
            assertFalse(MapSafetyState.state.value.radarPositionFresh)
        } finally { fixture.close() }
    }

    @Test fun acceptedPositionRenewsItsOwnDeadline() {
        val fixture = Fixture()
        try {
            fixture.emit(5f)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))
            fixture.emit(5f)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))
            assertTrue(MapSafetyState.state.value.radarPositionFresh)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6))
            assertFalse(MapSafetyState.state.value.radarPositionFresh)
        } finally { fixture.close() }
    }

    @Test fun stoppingPresentationCancelsTheOldDeadlineBeforeRecovery() {
        val fixture = Fixture()
        try {
            fixture.emit(5f)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(10))
            fixture.stopPresentation()
            assertFalse(MapSafetyState.state.value.radarPositionFresh)
            fixture.emit(5f)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6))
            assertTrue("The old deadline must not hide the recovered position", MapSafetyState.state.value.radarPositionFresh)
        } finally { fixture.close() }
    }

    @Test fun noNewMeasurementExpiresTheRadarPosition() {
        val fixture = Fixture()
        try {
            fixture.emit(5f)
            assertTrue(MapSafetyState.state.value.radarPositionFresh)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(16))
            assertFalse(MapSafetyState.state.value.radarPositionFresh)
            assertNull(MapSafetyState.state.value.radar)
        } finally { fixture.close() }
    }

    @Test fun rejectedInaccurateMeasurementsMustNotKeepOldRadarPositionFresh() {
        val fixture = Fixture()
        try {
            fixture.emit(5f)
            assertEquals(1, fixture.acceptedPositions)
            assertEquals("Radar 50", MapSafetyState.state.value.radar?.title)
            repeat(30) {
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
                fixture.emit(100f)
            }
            assertEquals("Fusion correctly rejected all inaccurate positions", 1, fixture.acceptedPositions)
            assertFalse("Old accepted position stays fresh after 30s of rejected GPS", MapSafetyState.state.value.radarPositionFresh)
            assertNull(MapSafetyState.state.value.radar)
        } finally { fixture.close() }
    }

    private class Fixture {
        private val context = RuntimeEnvironment.getApplication()
        @Suppress("UNCHECKED_CAST")
        private val health = LauncherEventBus.javaClass.getDeclaredField("_health").apply { isAccessible = true }
            .get(LauncherEventBus) as MutableStateFlow<LauncherEventBus.HealthState>
        private val savedHealth = health.value
        private val gps = DrivingActionSignals.javaClass.getDeclaredField("gps").apply { isAccessible = true }
        private val savedGps = gps.get(DrivingActionSignals)
        var acceptedPositions = 0
        private val coordinator = HomeTelemetryCoordinator()
        private val forwarding = HomeTelemetryCoordinator::class.java.getDeclaredMethod(
            "forwardRadarLocation", Location::class.java, Boolean::class.javaPrimitiveType
        ).apply { isAccessible = true }
        private val fusion = HomeMapFusionController(
            isFusionEnabled = { true }, vehicleSpeedSample = { null },
            applyRealLocation = {
                acceptedPositions++
                forwarding.invoke(coordinator, it, false)
                MapSafetyState.updateRadar(RadarSelection(RadarRecord(1L, 40.0, -3.0, "Radar 50"), 100f, true), RadarRuntimeStatus.READY)
            },
            applyPredictedLocation = {},
        )
        val controller = HomeLocationStatusController(
            context, context.getSharedPreferences("non-cold-radar-audit", Context.MODE_PRIVATE),
            isActivityDestroyed = { false }, updateGpsSpeed = {}, updateMapPosition = fusion::onGpsLocation,
            updateWeatherPosition = {}, updateGnssQuality = fusion::onGnssQualityChanged,
            onFixExpired = { MapSafetyState.setRadarPositionFresh(false) },
            registerGnss = { _, _, _ -> false }, sendAgpsCommand = { _, _ -> }
        )
        private val listener = Class.forName("${HomeLocationStatusController::class.java.name}\$SafeLocationListener")
            .getDeclaredConstructor(HomeLocationStatusController::class.java).apply { isAccessible = true }
            .newInstance(controller) as LocationListener
        init {
            ShadowSystemClock.advanceBy(Duration.ofSeconds(100))
            health.value = savedHealth.copy(lastGpsFixAtMs = 0L)
            gps.set(DrivingActionSignals, null)
            MapSafetyState.setRadarPositionFresh(false)
            controller.javaClass.getDeclaredField("locationListener").apply { isAccessible = true }.set(controller, listener)
        }
        fun emit(accuracyM: Float, ageMs: Long = 0L) = listener.onLocationChanged(Location("audit").apply {
            latitude = 40.0
            longitude = -3.0
            accuracy = accuracyM
            speed = 0f
            elapsedRealtimeNanos = (SystemClock.elapsedRealtime() - ageMs) * 1_000_000L
        })
        fun stopPresentation() = coordinator.stopSensors()
        fun close() {
            controller.detach()
            coordinator.detach()
            fusion.stop()
            health.value = savedHealth
            gps.set(DrivingActionSignals, savedGps)
            MapSafetyState.setRadarPositionFresh(false)
        }
    }
}
