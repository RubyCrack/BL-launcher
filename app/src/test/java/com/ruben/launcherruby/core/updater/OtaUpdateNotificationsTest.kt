package com.ruben.launcherruby.core.updater

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import io.mockk.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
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

    @Test fun foregroundFailureReplacesAvailableStatusAndStopsService() {
        mockkObject(OtaUpdateNotifications)
        val state = mockUpdater()
        val owner = Robolectric.buildService(OtaDownloadService::class.java).create()
        try {
            val service = owner.get()
            OtaUpdateNotifications.showStatus(service, state.value)
            every { OtaUpdateNotifications.createChannel(any()) } throws SecurityException("foreground denied") andThenAnswer {
                callOriginal()
            }
            assertEquals(android.app.Service.START_NOT_STICKY, start(service))
            verify(exactly = 1) { OtaUpdater.reportDownloadFailure(release.sha256, 1L, "foreground denied") }
            assertEquals("Actualización pendiente", notificationTitle())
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
        val notification = notifications().getNotification(OtaUpdateNotifications.STATUS_ID)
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
        val state = mockUpdater()
        coEvery { OtaUpdater.download(any(), release.sha256, 1L, any()) } coAnswers {
            state.value = state.value.copy(phase = OtaState.Phase.READY)
        }
        val owner = Robolectric.buildService(OtaDownloadService::class.java).create()
        try {
            start(owner.get())
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("Actualización lista para instalar", notificationTitle())
            assertNull(notifications().getNotification(OtaUpdateNotifications.PROGRESS_ID))
        } finally {
            owner.destroy()
            unmockkObject(OtaUpdater)
        }
    }

    @Test fun destroyingServicePausesQueuedResumeWithoutRestartingIt() {
        var generation = 1L
        val state = mockUpdater { generation }
        coEvery { OtaUpdater.download(any(), release.sha256, any(), any()) } coAnswers { awaitCancellation() }
        val owner = Robolectric.buildService(OtaDownloadService::class.java).create()
        try {
            val service = owner.get()
            start(service)
            shadowOf(Looper.getMainLooper()).idle()
            state.value = state.value.copy(phase = OtaState.Phase.PAUSED)
            generation = 2L
            start(service, generation, startId = 2)
            owner.destroy()
            shadowOf(Looper.getMainLooper()).idle()

            verify(exactly = 1) { OtaUpdater.pauseActiveDownload(release.sha256, 2L) }
            coVerify(exactly = 0) { OtaUpdater.download(any(), release.sha256, 2L, any()) }
            assertEquals("Descarga de actualización pausada", notificationTitle())
            assertTrue(shadowOf(service).isForegroundStopped)
        } finally {
            unmockkObject(OtaUpdater)
        }
    }

    @Test fun cancelledDownloadDoesNotFailQueuedResumeOfSameRelease() {
        var generation = 1L
        val state = mockUpdater { generation }
        val finishOldDownload = CompletableDeferred<Unit>()
        coEvery { OtaUpdater.download(any(), release.sha256, 1L, any()) } coAnswers {
            finishOldDownload.await()
            throw CancellationException("old download cancelled")
        }
        coEvery { OtaUpdater.download(any(), release.sha256, 2L, any()) } coAnswers {
            state.value = state.value.copy(phase = OtaState.Phase.READY)
        }
        val owner = Robolectric.buildService(OtaDownloadService::class.java).create()
        try {
            val service = owner.get()
            start(service)
            shadowOf(Looper.getMainLooper()).idle()
            state.value = state.value.copy(phase = OtaState.Phase.PAUSED)
            generation = 2L
            start(service, generation, startId = 2)
            start(service, 1L, startId = 3)
            finishOldDownload.complete(Unit)
            shadowOf(Looper.getMainLooper()).idle()

            coVerify(exactly = 1) { OtaUpdater.download(any(), release.sha256, 1L, any()) }
            coVerify(exactly = 1) { OtaUpdater.download(any(), release.sha256, 2L, any()) }
            assertEquals(OtaState.Phase.READY, state.value.phase)
            verify(exactly = 0) { OtaUpdater.reportDownloadFailure(any(), any(), any()) }
        } finally {
            owner.destroy()
            shadowOf(Looper.getMainLooper()).idle()
            unmockkObject(OtaUpdater)
        }
    }

    @Test fun supersededPauseDoesNotReplaceThePersistentStatus() {
        val context = RuntimeEnvironment.getApplication()
        OtaUpdateNotifications.showStatus(context, OtaState(OtaState.Phase.AVAILABLE, release = release))
        val available = notificationTitle()
        assertNotNull(available)

        OtaUpdateNotifications.showStatus(context, OtaState(OtaState.Phase.PAUSED, release = release)) { false }

        assertEquals(available, notificationTitle())
    }

    @Test fun pausedAndErrorStatusesRemainRecoverableAndSeparateFromReady() {
        val context = RuntimeEnvironment.getApplication()
        for ((phase, title) in listOf(OtaState.Phase.PAUSED to "Descarga de actualización pausada",
                OtaState.Phase.ERROR to "Actualización pendiente")) {
            OtaUpdateNotifications.showStatus(context, OtaState(phase, release = release))
            assertEquals(title, notificationTitle())
        }
    }

    @Test fun servicePublishesPausedWhenDownloadWasPausedBeforeStart() = withAvailableRelease {
        val generation = reserveDownload()
        OtaUpdater.pauseActiveDownload()
        val paused = OtaUpdater.state.value
        val owner = Robolectric.buildService(OtaDownloadService::class.java).create()
        try {
            start(owner.get(), generation)
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(OtaState.Phase.PAUSED, paused.phase)
            assertEquals(paused, OtaUpdater.state.value)
            assertFalse(OtaUpdater.isDownloadRequested(release.sha256))
            assertEquals("Descarga de actualización pausada", notificationTitle())
            assertNull(notifications().getNotification(OtaUpdateNotifications.PROGRESS_ID))
            assertTrue(shadowOf(owner.get()).isStoppedBySelf)
        } finally {
            owner.destroy()
        }
    }

    @Test fun destroyingServiceBeforeDownloadStartsPublishesPausedStatus() = withAvailableRelease {
        val generation = reserveDownload()
        val owner = Robolectric.buildService(OtaDownloadService::class.java).create()
        try {
            start(owner.get(), generation)

            assertEquals(OtaState.Phase.AVAILABLE, OtaUpdater.state.value.phase)
            assertTrue(OtaUpdater.isDownloadRequested(release.sha256))
            assertNotNull(notifications().getNotification(OtaUpdateNotifications.PROGRESS_ID))
        } finally {
            owner.destroy()
        }
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(OtaState.Phase.PAUSED, OtaUpdater.state.value.phase)
        assertEquals(release, OtaUpdater.state.value.release)
        assertFalse(OtaUpdater.isDownloadRequested(release.sha256))
        assertEquals("Descarga de actualización pausada", notificationTitle())
        assertNull(notifications().getNotification(OtaUpdateNotifications.PROGRESS_ID))
    }

    @Test fun staleServiceIntentCannotConsumeNewReservationForSameRelease() = withAvailableRelease {
        val staleGeneration = reserveDownload()
        OtaUpdater.pauseActiveDownload()
        OtaUpdateNotifications.showStatus(RuntimeEnvironment.getApplication(), OtaUpdater.state.value)
        val status = notifications().getNotification(OtaUpdateNotifications.STATUS_ID)
        assertNotNull(status)
        assertNotEquals(staleGeneration, reserveDownload())
        val reserved = OtaUpdater.state.value
        val owner = Robolectric.buildService(OtaDownloadService::class.java).create()
        try {
            val service = owner.get()
            start(service, staleGeneration)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(shadowOf(service).isStoppedBySelf)
        } finally {
            owner.destroy()
        }

        assertEquals(reserved, OtaUpdater.state.value)
        assertTrue(OtaUpdater.isDownloadRequested(release.sha256))
        assertSame(status, notifications().getNotification(OtaUpdateNotifications.STATUS_ID))
        assertNull(notifications().getNotification(OtaUpdateNotifications.PROGRESS_ID))
    }

    @Test fun staleServiceIntentCannotReplaceCurrentProgress() {
        mockUpdater { 2L }
        coEvery { OtaUpdater.download(any(), release.sha256, 2L, any()) } coAnswers { awaitCancellation() }
        val current = Robolectric.buildService(OtaDownloadService::class.java).create()
        val stale = Robolectric.buildService(OtaDownloadService::class.java).create()
        try {
            start(current.get(), 2L)
            shadowOf(Looper.getMainLooper()).idle()
            val progress = notifications().getNotification(OtaUpdateNotifications.PROGRESS_ID)
            assertNotNull(progress)

            val staleService = stale.get()
            start(staleService, 1L)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(shadowOf(staleService).isForegroundStopped)
            assertSame(progress, notifications().getNotification(OtaUpdateNotifications.PROGRESS_ID))
            assertNull(notificationTitle())
            coVerify(exactly = 0) { OtaUpdater.download(any(), any(), 1L, any()) }
            verify(exactly = 0) { OtaUpdater.clearPendingDownload(any(), any()) }
        } finally {
            stale.destroy()
            current.destroy()
            shadowOf(Looper.getMainLooper()).idle()
            unmockkObject(OtaUpdater)
        }
    }

    @Test fun oldServiceCompletionDoesNotClearNewServiceProgress() {
        var generation = 1L
        val state = mockUpdater { generation }
        val finishOld = CompletableDeferred<Unit>()
        lateinit var oldProgress: (Int) -> Unit
        coEvery { OtaUpdater.download(any(), release.sha256, 1L, any()) } coAnswers {
            oldProgress = arg(3)
            finishOld.await()
            throw CancellationException("old download cancelled")
        }
        coEvery { OtaUpdater.download(any(), release.sha256, 2L, any()) } coAnswers {
            state.value = state.value.copy(phase = OtaState.Phase.DOWNLOADING)
            arg<(Int) -> Unit>(3)(65)
            awaitCancellation()
        }
        val old = Robolectric.buildService(OtaDownloadService::class.java).create()
        val current = Robolectric.buildService(OtaDownloadService::class.java).create()
        try {
            start(old.get())
            shadowOf(Looper.getMainLooper()).idle()
            generation = 2L
            start(current.get(), generation)
            shadowOf(Looper.getMainLooper()).idle()
            oldProgress(50)
            finishOld.complete(Unit)
            shadowOf(Looper.getMainLooper()).idle()

            val progress = notifications().getNotification(OtaUpdateNotifications.PROGRESS_ID)
            assertNotNull(progress)
            assertEquals("Descargando APK: 65 %", progress.extras.getString(Notification.EXTRA_TEXT))
            assertNull(notificationTitle())
        } finally {
            old.destroy()
            current.destroy()
            shadowOf(Looper.getMainLooper()).idle()
            unmockkObject(OtaUpdater)
        }
    }

    @Test fun lateProgressAfterDestroyCannotRecreateProgressNotification() {
        val state = mockUpdater()
        lateinit var progress: (Int) -> Unit
        coEvery { OtaUpdater.download(any(), release.sha256, 1L, any()) } coAnswers {
            state.value = state.value.copy(phase = OtaState.Phase.DOWNLOADING)
            progress = arg(3)
            awaitCancellation()
        }
        val owner = Robolectric.buildService(OtaDownloadService::class.java).create()
        try {
            start(owner.get())
            shadowOf(Looper.getMainLooper()).idle()
            owner.destroy()
            progress(50)
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals("Descarga de actualización pausada", notificationTitle())
            assertNull(notifications().getNotification(OtaUpdateNotifications.PROGRESS_ID))
        } finally {
            unmockkObject(OtaUpdater)
        }
    }

    private fun mockUpdater(currentGeneration: () -> Long = { 1L }): MutableStateFlow<OtaState> {
        mockkObject(OtaUpdater)
        val state = MutableStateFlow(OtaState(OtaState.Phase.AVAILABLE, release = release))
        every { OtaUpdater.state } returns state
        every { OtaUpdater.isDownloadRequested(release.sha256) } returns true
        every { OtaUpdater.isPausedBeforeStart(release.sha256) } returns false
        every { OtaUpdater.withCurrentDownload(release.sha256, any(), any()) } answers {
            if (secondArg<Long>() == currentGeneration()) thirdArg<(OtaState) -> Unit>()(state.value)
        }
        every { OtaUpdater.pauseActiveDownload(release.sha256, any()) } answers {
            state.value = state.value.copy(phase = OtaState.Phase.PAUSED)
        }
        every { OtaUpdater.reportDownloadFailure(release.sha256, any(), any()) } answers {
            if (secondArg<Long>() == currentGeneration()) {
                state.value = state.value.copy(phase = OtaState.Phase.ERROR, message = thirdArg())
            }
        }
        every { OtaUpdater.clearPendingDownload(release.sha256, any()) } just Runs
        return state
    }

    private fun withAvailableRelease(test: () -> Unit) {
        val state = OtaUpdater.state as MutableStateFlow<OtaState>
        val previous = state.value
        state.value = OtaState(OtaState.Phase.AVAILABLE, release = release)
        try {
            test()
        } finally {
            OtaUpdater.pauseActiveDownload()
            state.value = previous
        }
    }

    private fun reserveDownload(): Long {
        var generation: Long? = null
        OtaUpdater.requestDownloadWithGeneration { selected, token ->
            assertEquals(release, selected)
            generation = token
        }
        return checkNotNull(generation)
    }

    private fun start(service: OtaDownloadService, generation: Long = 1L, startId: Int = 1): Int =
        service.onStartCommand(Intent(service, OtaDownloadService::class.java)
            .setAction(OtaDownloadService.ACTION_START)
            .putExtra(OtaDownloadService.EXTRA_SHA256, release.sha256)
            .putExtra(OtaDownloadService.EXTRA_GENERATION, generation), 0, startId)

    private fun notifications() = shadowOf(
        RuntimeEnvironment.getApplication().getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    )

    private fun notificationTitle() = notifications().getNotification(OtaUpdateNotifications.STATUS_ID)
        ?.extras?.getString(Notification.EXTRA_TITLE)
}
