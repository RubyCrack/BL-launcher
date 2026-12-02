package com.ruben.launcherruby.core.updater

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class OtaUpdateNotificationsTest {
    private val release = OtaRelease(99999, "99.0.0", "", "https://example.invalid/update.apk", 100, "a".repeat(64), false)

    @Test fun foregroundFailureReportsFailureAndStopsService() {
        mockkObject(OtaUpdater, OtaUpdateNotifications)
        val state = MutableStateFlow(OtaState(OtaState.Phase.AVAILABLE, release = release))
        every { OtaUpdater.state } returns state
        every { OtaUpdateNotifications.createChannel(any()) } throws SecurityException("foreground denied")
        every { OtaUpdater.reportDownloadFailure(any(), any()) } just Runs
        val owner = Robolectric.buildService(OtaDownloadService::class.java).create()
        try {
            val service = owner.get()
            val intent = Intent(service, OtaDownloadService::class.java).setAction(OtaDownloadService.ACTION_START)
                .putExtra(OtaDownloadService.EXTRA_SHA256, release.sha256)
            assertEquals(android.app.Service.START_NOT_STICKY, service.onStartCommand(intent, 0, 1))
            verify(exactly = 1) { OtaUpdater.reportDownloadFailure(release.sha256, "foreground denied") }
            assertTrue(shadowOf(service).isStoppedBySelf)
        } finally {
            owner.destroy()
            unmockkObject(OtaUpdater, OtaUpdateNotifications)
        }
    }

    @Test fun readyNotificationIsActionableAndDoesNotClaimInstallation() {
        val context = RuntimeEnvironment.getApplication()
        OtaUpdateNotifications.showStatus(context, OtaState(OtaState.Phase.READY, release = release))
        shadowOf(Looper.getMainLooper()).idle()
        val manager = shadowOf(context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
        val notification = manager.getNotification(OtaUpdateNotifications.STATUS_ID)
        assertNotNull(notification)
        assertEquals("Actualización lista para instalar", notification.extras.getString(Notification.EXTRA_TITLE))
        assertTrue(notification.extras.getString(Notification.EXTRA_TEXT)!!.contains("verificada"))
        assertEquals(0, notification.flags and Notification.FLAG_ONGOING_EVENT)
        val intent = shadowOf(notification.contentIntent).savedIntent
        assertEquals("system", intent.getStringExtra("settings_section"))
        assertEquals("update", intent.getStringExtra("settings_tab"))
        assertNotEquals(OtaUpdateNotifications.PROGRESS_ID, OtaUpdateNotifications.STATUS_ID)
    }

    @Test fun completionLeavesReadyNotificationAfterForegroundServiceStops() {
        mockkObject(OtaUpdater)
        val state = MutableStateFlow(OtaState(OtaState.Phase.AVAILABLE, release = release))
        every { OtaUpdater.state } returns state
        coEvery { OtaUpdater.download(any(), release.sha256, any()) } coAnswers {
            state.value = OtaState(OtaState.Phase.READY, release = release)
        }
        val owner = Robolectric.buildService(OtaDownloadService::class.java).create()
        try {
            val service = owner.get()
            service.onStartCommand(Intent(service, OtaDownloadService::class.java)
                .setAction(OtaDownloadService.ACTION_START)
                .putExtra(OtaDownloadService.EXTRA_SHA256, release.sha256), 0, 1)
            shadowOf(Looper.getMainLooper()).idle()
            val notifications = shadowOf(service.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            assertNotNull(notifications.getNotification(OtaUpdateNotifications.STATUS_ID))
            assertNull(notifications.getNotification(OtaUpdateNotifications.PROGRESS_ID))
        } finally {
            owner.destroy()
            unmockkObject(OtaUpdater)
        }
    }

    @Test fun destroyingServiceCannotRestartAQueuedResume() {
        mockkObject(OtaUpdater, OtaUpdateNotifications)
        val state = MutableStateFlow(OtaState(OtaState.Phase.AVAILABLE, release = release))
        every { OtaUpdater.state } returns state
        every { OtaUpdater.pauseActiveDownload() } answers { state.value = state.value.copy(phase = OtaState.Phase.PAUSED) }
        every { OtaUpdater.reportDownloadFailure(any(), any()) } just Runs
        coEvery { OtaUpdater.download(any(), release.sha256, any()) } coAnswers { awaitCancellation() }
        val owner = Robolectric.buildService(OtaDownloadService::class.java).create()
        try {
            val service = owner.get()
            val intent = Intent(service, OtaDownloadService::class.java).setAction(OtaDownloadService.ACTION_START)
                .putExtra(OtaDownloadService.EXTRA_SHA256, release.sha256)
            service.onStartCommand(intent, 0, 1)
            shadowOf(Looper.getMainLooper()).idle()
            state.value = state.value.copy(phase = OtaState.Phase.PAUSED)
            service.onStartCommand(intent, 0, 2)
            owner.destroy()
            shadowOf(Looper.getMainLooper()).idle()
            verify(exactly = 1) { OtaUpdateNotifications.download(any(), 0) }
            assertTrue(shadowOf(service).isForegroundStopped)
        } finally {
            unmockkObject(OtaUpdater, OtaUpdateNotifications)
        }
    }

    @Test fun cancelledDownloadDoesNotFailQueuedResumeOfSameRelease() {
        mockkObject(OtaUpdater, OtaUpdateNotifications)
        val state = MutableStateFlow(OtaState(OtaState.Phase.AVAILABLE, release = release))
        val finishOldDownload = CompletableDeferred<Unit>()
        var downloads = 0
        every { OtaUpdater.state } returns state
        every { OtaUpdater.reportDownloadFailure(any(), any()) } answers {
            state.value = state.value.copy(phase = OtaState.Phase.ERROR)
        }
        coEvery { OtaUpdater.download(any(), release.sha256, any()) } coAnswers {
            if (++downloads == 1) {
                finishOldDownload.await()
                throw CancellationException("old download cancelled")
            }
            state.value = state.value.copy(phase = OtaState.Phase.READY)
        }
        val owner = Robolectric.buildService(OtaDownloadService::class.java).create()
        try {
            val service = owner.get()
            val intent = Intent(service, OtaDownloadService::class.java).setAction(OtaDownloadService.ACTION_START)
                .putExtra(OtaDownloadService.EXTRA_SHA256, release.sha256)
            service.onStartCommand(intent, 0, 1)
            shadowOf(Looper.getMainLooper()).idle()
            state.value = state.value.copy(phase = OtaState.Phase.PAUSED)
            service.onStartCommand(intent, 0, 2)
            finishOldDownload.complete(Unit)
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(2, downloads)
            assertEquals(OtaState.Phase.READY, state.value.phase)
            verify(exactly = 0) { OtaUpdater.reportDownloadFailure(any(), any()) }
        } finally {
            owner.destroy()
            unmockkObject(OtaUpdater, OtaUpdateNotifications)
        }
    }

    @Test fun pausedAndErrorStatusesRemainRecoverableAndSeparateFromReady() {
        val context = RuntimeEnvironment.getApplication()
        for ((phase, title) in listOf(OtaState.Phase.PAUSED to "Descarga de actualización pausada",
                OtaState.Phase.ERROR to "Actualización pendiente")) {
            OtaUpdateNotifications.showStatus(context, OtaState(phase, release = release))
            val notification = shadowOf(context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .getNotification(OtaUpdateNotifications.STATUS_ID)
            assertEquals(title, notification.extras.getString(Notification.EXTRA_TITLE))
        }
    }
}
