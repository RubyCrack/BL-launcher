package com.ruben.launcherruby.ui.home.startup

import android.app.Application
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.ui.common.InAppAlertManager
import com.ruben.launcherruby.ui.common.InAppAlertPriority
import com.ruben.launcherruby.utils.McuState
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeStartupHealthControllerTest {

    @Test fun defersAlertWhilePowerIsOffOrHomeIsBackgroundedUntilResumedAndAwake() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        mockkObject(DispatcherProvider, MapDiagnostics, InAppAlertManager)
        every { DispatcherProvider.telemetry } returns dispatcher
        every { InAppAlertManager.showStartup(any(), any(), any()) } returns Unit
        every { MapDiagnostics.inspect(any()) } returns MapDiagnostics.State(
            environment = MapDiagnostics.Environment(
                apiKeyPresent = false,
                playServicesOk = true,
                playServicesStatus = "OK",
                internetLikelyOk = true
            ),
            lastMapReadyAgeMs = null,
            lastError = null
        )
        val musicManager = mockk<MusicManager> {
            every { tienePermisoNotificaciones() } returns false
        }
        val powerState = MutableStateFlow(McuState(powerAwake = false, accActive = false))
        val activityController = Robolectric.buildActivity(AppCompatActivity::class.java).create().start()
        try {
            val controller = HomeStartupHealthController(
                activity = activityController.get(),
                lifecycleScope = activityController.get().lifecycleScope,
                musicManager = musicManager,
                powerState = powerState
            )

            // 7s elapses while sleeping + backgrounded: must NOT inspect or show yet.
            controller.scheduleCheck()
            advanceTimeBy(7_000L)
            runCurrent()
            verify(exactly = 0) { MapDiagnostics.inspect(any()) }
            verify(exactly = 0) { InAppAlertManager.showStartup(any(), any(), any()) }

            // Home becomes RESUMED, still sleeping: must remain pending without inspecting.
            activityController.resume()
            runCurrent()
            verify(exactly = 0) { MapDiagnostics.inspect(any()) }
            verify(exactly = 0) { InAppAlertManager.showStartup(any(), any(), any()) }

            // Activity pauses again while waking: must wait until Home returns to RESUMED.
            activityController.pause()
            powerState.value = McuState(powerAwake = true, accActive = true)
            runCurrent()
            verify(exactly = 0) { MapDiagnostics.inspect(any()) }
            verify(exactly = 0) { InAppAlertManager.showStartup(any(), any(), any()) }

            // Returning to Home while awake fires the pending check cleanly once.
            activityController.resume()
            runCurrent()
            verify(exactly = 1) { MapDiagnostics.inspect(any()) }
            verify(exactly = 1) {
                InAppAlertManager.showStartup(any(), any(), InAppAlertPriority.WARNING)
            }
        } finally {
            activityController.destroy()
            unmockkObject(DispatcherProvider, MapDiagnostics, InAppAlertManager)
            Dispatchers.resetMain()
        }
    }

    @Test fun defersShowStartupIfPowerDropsDuringInspectionAndReinspectsOnWake() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        mockkObject(DispatcherProvider, MapDiagnostics, InAppAlertManager)
        every { DispatcherProvider.telemetry } returns dispatcher
        every { InAppAlertManager.showStartup(any(), any(), any()) } returns Unit
        val powerState = MutableStateFlow(McuState(powerAwake = true, accActive = true))
        val inspectEntered = CompletableDeferred<Unit>()
        var inspectCalls = 0
        every { MapDiagnostics.inspect(any()) } answers {
            if (++inspectCalls == 1) {
                inspectEntered.complete(Unit)
                powerState.value = McuState(powerAwake = false, accActive = false)
            }
            MapDiagnostics.State(
                environment = MapDiagnostics.Environment(
                    apiKeyPresent = false,
                    playServicesOk = true,
                    playServicesStatus = "OK",
                    internetLikelyOk = true
                ),
                lastMapReadyAgeMs = null,
                lastError = null
            )
        }
        val musicManager = mockk<MusicManager> {
            every { tienePermisoNotificaciones() } returns false
        }
        val activityController = Robolectric.buildActivity(AppCompatActivity::class.java).create().start().resume()
        try {
            val controller = HomeStartupHealthController(
                activity = activityController.get(),
                lifecycleScope = activityController.get().lifecycleScope,
                musicManager = musicManager,
                powerState = powerState
            )
            controller.scheduleCheck()
            advanceTimeBy(7_000L)
            runCurrent()
            assertEquals(true, inspectEntered.isCompleted)
            verify(exactly = 1) { MapDiagnostics.inspect(any()) }
            verify(exactly = 0) { InAppAlertManager.showStartup(any(), any(), any()) }

            powerState.value = McuState(powerAwake = true, accActive = true)
            runCurrent()
            verify(exactly = 2) { MapDiagnostics.inspect(any()) }
            verify(exactly = 1) {
                InAppAlertManager.showStartup(any(), any(), InAppAlertPriority.WARNING)
            }
        } finally {
            activityController.destroy()
            unmockkObject(DispatcherProvider, MapDiagnostics, InAppAlertManager)
            Dispatchers.resetMain()
        }
    }
}
