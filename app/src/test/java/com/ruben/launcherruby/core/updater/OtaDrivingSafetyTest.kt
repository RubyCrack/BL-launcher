package com.ruben.launcherruby.core.updater

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import com.ruben.launcherruby.core.safety.DrivingActionPolicy
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.core.safety.SpeedSample
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.ui.common.InAppAlertManager
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class OtaDrivingSafetyTest {
    @Test fun queuedPausedPopupIsDiscardedIfSameReleaseIsReservedAgainBeforeDelivery() = withSignals {
        val context = RuntimeEnvironment.getApplication()
        val release = OtaRelease(99999, "99.0.0", "", "https://example.invalid/update.apk", 100, "a".repeat(64), false)
        val state = OtaUpdater.state as MutableStateFlow<OtaState>
        val previous = state.value
        val notifications = shadowOf(context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
        val owner = Robolectric.buildService(OtaDownloadService::class.java).create()
        mockkObject(InAppAlertManager)
        every { InAppAlertManager.show(any(), any(), any()) } returns true
        try {
            state.value = OtaState(OtaState.Phase.AVAILABLE, release = release)
            lateinit var intent: Intent
            OtaUpdater.requestDownloadWithGeneration { _, generation ->
                intent = Intent(context, OtaDownloadService::class.java)
                    .setAction(OtaDownloadService.ACTION_START)
                    .putExtra(OtaDownloadService.EXTRA_SHA256, release.sha256)
                    .putExtra(OtaDownloadService.EXTRA_GENERATION, generation)
            }
            OtaUpdater.pauseActiveDownload()
            val paused = state.value
            DrivingActionSignals.updateVehicle(0, SystemClock.elapsedRealtime())
            owner.get().onStartCommand(intent, 0, 1)
            val notification = notifications.getNotification(OtaUpdateNotifications.STATUS_ID)
            assertEquals("Descarga de actualización pausada", notification.extras.getString(Notification.EXTRA_TITLE))

            OtaUpdater.requestDownload { }
            assertTrue(OtaUpdater.isDownloadRequested(release.sha256))
            assertSame(paused, state.value)
            shadowOf(Looper.getMainLooper()).idle()

            verify(exactly = 0) { InAppAlertManager.show(any(), any(), any()) }
        } finally {
            owner.destroy()
            OtaUpdater.pauseActiveDownload()
            state.value = previous
            unmockkObject(InAppAlertManager)
        }
    }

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

    @Test fun installerIntentDoesNotDependOnMissingOrNoisyGpsSpeed() = withSignals {
        val context = RuntimeEnvironment.getApplication()
        val file = File(context.filesDir, "updates/test.apk").apply { parentFile!!.mkdirs(); writeText("fixture") }
        try {
            for (speed in listOf(null, 1, 3, 0)) {
                clearSignals()
                speed?.let { DrivingActionSignals.updateGps(it, SystemClock.elapsedRealtime()) }
                val intent = OtaUpdater.installIntent(context, file)
                assertEquals(android.content.Intent.ACTION_VIEW, intent.action)
                assertEquals("application/vnd.android.package-archive", intent.type)
            }
        } finally { file.delete() }
    }

    @Test fun statusPopupRequiresFreshZeroFromEveryAvailableSource() = withSignals {
        val context = RuntimeEnvironment.getApplication()
        val release = OtaRelease(99999, "99.0.0", "", "https://example.invalid/update.apk", 100, "a".repeat(64), false)
        mockkObject(AlertUtils)
        every { AlertUtils.showWhenStationary(any(), any(), any()) } just Runs
        try {
            for (speed in listOf(null, 1, 30)) {
                clearSignals()
                speed?.let { DrivingActionSignals.updateVehicle(it, SystemClock.elapsedRealtime()) }
                OtaUpdateNotifications.showStatus(context, OtaState(OtaState.Phase.READY, release = release))
            }
            verify(exactly = 0) { AlertUtils.showWhenStationary(any(), any(), any()) }
            clearSignals()
            DrivingActionSignals.updateVehicle(0, SystemClock.elapsedRealtime())
            OtaUpdateNotifications.showStatus(context, OtaState(OtaState.Phase.READY, release = release))
            verify(exactly = 1) { AlertUtils.showWhenStationary(any(), any(), any()) }
        } finally { unmockkObject(AlertUtils) }
    }

    private fun clearSignals() = fields.forEach { it.set(null, null) }
    private fun withSignals(block: () -> Unit) {
        val saved = fields.map { it.get(null) }
        try { clearSignals(); block() } finally { fields.zip(saved).forEach { (field, value) -> field.set(null, value) } }
    }
    private val fields get() = listOf("vehicle", "gps").map {
        DrivingActionSignals.javaClass.getDeclaredField(it).apply { isAccessible = true }
    }
}
