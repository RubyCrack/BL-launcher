package com.ruben.launcherruby.core.updater

import android.app.Application
import android.Manifest
import android.location.Location
import android.location.LocationManager
import android.os.SystemClock
import android.os.Looper
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.core.safety.DrivingActionPolicy
import com.ruben.launcherruby.core.safety.SpeedSample
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.ui.common.InAppAlertManager
import io.mockk.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class OtaDrivingSafetyTest {
    @Test fun queuedStatusPopupIsDiscardedIfVehicleStartsBeforeMainDelivery() = withSignals {
        val context = RuntimeEnvironment.getApplication()
        val release = OtaRelease(99999, "99.0.0", "", "https://example.invalid/update.apk", 100, "a".repeat(64), false)
        mockkObject(InAppAlertManager)
        every { InAppAlertManager.show(any(), any(), any()) } returns false
        try {
            DrivingActionSignals.updateVehicle(0, SystemClock.elapsedRealtime())
            OtaUpdateNotifications.showStatus(context, OtaState(OtaState.Phase.READY, release = release))
            DrivingActionSignals.updateVehicle(30, SystemClock.elapsedRealtime())
            shadowOf(Looper.getMainLooper()).idle()
            verify(exactly = 0) { InAppAlertManager.show(any(), any(), any()) }
        } finally { unmockkObject(InAppAlertManager) }
    }

    @Test fun strictStationaryPolicyRejectsStaleOrConflictingSpeedWithoutChangingGenericTolerance() {
        val zero = SpeedSample(0, 1_000)
        assertTrue(DrivingActionPolicy.isStationary(zero, null, 6_000))
        assertFalse(DrivingActionPolicy.isStationary(zero, null, 6_001))
        assertFalse(DrivingActionPolicy.isStationary(zero, SpeedSample(1, 1_000), 1_000))
        assertFalse(DrivingActionPolicy.isStationary(null, null, 1_000))
        assertTrue(DrivingActionPolicy.isStationary(zero, zero, 1_000))
    }

    @Test fun installerRejectsMovingCrawlingAndUnknownSpeed() = withSignals {
        val context = RuntimeEnvironment.getApplication()
        val file = File(context.filesDir, "updates/test.apk").apply { parentFile!!.mkdirs(); writeText("fixture") }
        try {
            for (speed in listOf(null, 1, 2, 30)) {
                clearSignals()
                speed?.let { DrivingActionSignals.updateVehicle(it, SystemClock.elapsedRealtime()) }
                assertThrows("Must reject speed=$speed", IllegalStateException::class.java) {
                    OtaUpdater.installIntent(context, file)
                }
            }
        } finally { file.delete() }
    }

    @Test fun otaGpsProvesStopWithoutCanAndReleasesItsListener() = withSignals {
        val context = RuntimeEnvironment.getApplication()
        shadowOf(context).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val manager = shadowOf(context.getSystemService(LocationManager::class.java))
        val provider = LocationManager.GPS_PROVIDER
        manager.setProviderEnabled(provider, true)
        runBlocking {
            val fixes = launch(start = CoroutineStart.UNDISPATCHED) { OtaStationaryGps.track(context) }
            try {
                fun simulate(speedMps: Float) {
                    org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(1))
                    manager.simulateLocation(Location(provider).apply {
                        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                        speed = speedMps
                        speedAccuracyMetersPerSecond = 0.1f
                    })
                    shadowOf(Looper.getMainLooper()).idle()
                }

                assertFalse(DrivingActionSignals.isOtaStationary())
                simulate(0f)
                assertTrue(DrivingActionSignals.isOtaStationary())
                manager.setProviderEnabled(provider, false)
                shadowOf(Looper.getMainLooper()).idle()
                assertFalse(DrivingActionSignals.isOtaStationary())
                manager.setProviderEnabled(provider, true)
                simulate(0f)
                assertTrue(DrivingActionSignals.isOtaStationary())
                simulate(0.1f)
                assertFalse(DrivingActionSignals.isOtaStationary())
            } finally {
                fixes.cancelAndJoin()
            }
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(1))
            manager.simulateLocation(Location(provider).apply {
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                speed = 0f
            })
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(DrivingActionSignals.isOtaStationary())
        }
    }

    @Test fun otaGpsRequiresCurrentSessionQualityAndPowerRevision() = withSignals {
        val power = kotlinx.coroutines.flow.MutableStateFlow(com.ruben.launcherruby.utils.McuState(powerRevision = 41))
        mockkObject(com.ruben.launcherruby.utils.JancarMcuEventMonitor)
        every { com.ruben.launcherruby.utils.JancarMcuEventMonitor.state } returns power
        val session = DrivingActionSignals.beginOtaGps(41)
        fun fix(speed: Float? = 0f, accuracy: Float? = 0.1f, horizontalAccuracy: Float? = null): Location =
            Location(LocationManager.GPS_PROVIDER).apply {
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                speed?.let { this.speed = it }
                accuracy?.let { speedAccuracyMetersPerSecond = it }
                horizontalAccuracy?.let { this.accuracy = it }
            }
        fun advance() = org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(1))
        try {
            advance(); DrivingActionSignals.updateOtaGps(session, fix())
            assertTrue(DrivingActionSignals.isOtaStationary())
            advance(); DrivingActionSignals.updateOtaGps(session, fix(speed = null))
            assertFalse(DrivingActionSignals.isOtaStationary())
            advance(); DrivingActionSignals.updateOtaGps(session, fix(accuracy = null))
            assertFalse(DrivingActionSignals.isOtaStationary())
            advance(); DrivingActionSignals.updateOtaGps(session, fix(accuracy = null, horizontalAccuracy = 6f))
            assertTrue(DrivingActionSignals.isOtaStationary())
            advance(); DrivingActionSignals.updateOtaGps(session, fix(accuracy = null, horizontalAccuracy = 30f))
            assertFalse(DrivingActionSignals.isOtaStationary())
            advance(); DrivingActionSignals.updateOtaGps(session, fix(accuracy = 1.1f, horizontalAccuracy = 6f))
            assertFalse(DrivingActionSignals.isOtaStationary())
            advance(); DrivingActionSignals.updateOtaGps(session, fix(speed = 0.1f, accuracy = null))
            DrivingActionSignals.updateVehicle(0, SystemClock.elapsedRealtime())
            assertFalse(DrivingActionSignals.isOtaStationary())
            advance(); DrivingActionSignals.updateOtaGps(session, fix(speed = null))
            assertFalse(DrivingActionSignals.isOtaStationary())
            advance(); DrivingActionSignals.updateOtaGps(session, fix())
            power.value = power.value.copy(powerRevision = 42)
            assertFalse(DrivingActionSignals.isOtaStationary())
        } finally {
            DrivingActionSignals.endOtaGps(session)
            unmockkObject(com.ruben.launcherruby.utils.JancarMcuEventMonitor)
        }
    }

    @Test fun otaRejectsUnscopedFutureAndExpiredGpsEvidence() = withSignals {
        val session = DrivingActionSignals.beginOtaGps(com.ruben.launcherruby.utils.JancarMcuEventMonitor.state.value.powerRevision)
        fun fix(atMs: Long) = Location(LocationManager.GPS_PROVIDER).apply {
            elapsedRealtimeNanos = atMs * 1_000_000L
            speed = 0f
            speedAccuracyMetersPerSecond = 0.1f
        }
        try {
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(1))
            val now = SystemClock.elapsedRealtime()
            DrivingActionSignals.updateGps(0, now)
            assertFalse(DrivingActionSignals.isOtaStationary())
            DrivingActionSignals.updateOtaGps(session, fix(now))
            assertTrue(DrivingActionSignals.isOtaStationary())
            DrivingActionSignals.updateOtaGps(session, fix(now + 1_000))
            assertFalse(DrivingActionSignals.isOtaStationary())
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(1))
            DrivingActionSignals.updateOtaGps(session, fix(SystemClock.elapsedRealtime()))
            assertTrue(DrivingActionSignals.isOtaStationary())
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(6))
            assertFalse(DrivingActionSignals.isOtaStationary())
        } finally { DrivingActionSignals.endOtaGps(session) }
    }

    @Test fun oldRevisionVehicleCannotBeRetaggedAndGenericMovementVetoesOtaStop() = withSignals {
        val power = kotlinx.coroutines.flow.MutableStateFlow(com.ruben.launcherruby.utils.McuState(powerRevision = 2))
        mockkObject(com.ruben.launcherruby.utils.JancarMcuEventMonitor)
        every { com.ruben.launcherruby.utils.JancarMcuEventMonitor.state } returns power
        try {
            val now = SystemClock.elapsedRealtime()
            DrivingActionSignals.updateVehicle(0, now, powerRevision = 1)
            assertFalse(DrivingActionSignals.isOtaStationary())
            DrivingActionSignals.updateVehicle(0, now + 1, powerRevision = 2)
            assertTrue(DrivingActionSignals.isOtaStationary(now + 1))
            DrivingActionSignals.updateGps(1, now + 1)
            assertFalse(DrivingActionSignals.isOtaStationary(now + 1))
        } finally { unmockkObject(com.ruben.launcherruby.utils.JancarMcuEventMonitor) }
    }

    @Test fun statusPopupRequiresFreshZeroFromEveryAvailableSource() = withSignals {
        val context = RuntimeEnvironment.getApplication()
        val release = OtaRelease(99999, "99.0.0", "", "https://example.invalid/update.apk", 100, "a".repeat(64), false)
        mockkObject(AlertUtils)
        every { AlertUtils.showWhenStationary(any(), any()) } just Runs
        try {
            for (speed in listOf(null, 1, 30)) {
                clearSignals()
                speed?.let { DrivingActionSignals.updateVehicle(it, SystemClock.elapsedRealtime()) }
                OtaUpdateNotifications.showStatus(context, OtaState(OtaState.Phase.READY, release = release))
            }
            verify(exactly = 0) { AlertUtils.showWhenStationary(any(), any()) }
            clearSignals()
            DrivingActionSignals.updateVehicle(0, SystemClock.elapsedRealtime())
            OtaUpdateNotifications.showStatus(context, OtaState(OtaState.Phase.READY, release = release))
            verify(exactly = 1) { AlertUtils.showWhenStationary(any(), any()) }
        } finally { unmockkObject(AlertUtils) }
    }

    private fun clearSignals() = fields.forEach { it.set(null, null) }
    private fun withSignals(block: () -> Unit) {
        val saved = fields.map { it.get(null) }
        try { clearSignals(); block() } finally { fields.zip(saved).forEach { (field, value) -> field.set(null, value) } }
    }
    private val fields get() = listOf("vehicle", "gps", "vehicleRevision").map {
        DrivingActionSignals.javaClass.getDeclaredField(it).apply { isAccessible = true }
    }
}
