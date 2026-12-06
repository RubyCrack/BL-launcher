package com.ruben.launcherruby.ui.home

import android.Manifest
import android.app.Application
import com.ruben.launcherruby.core.diagnostics.recording.DiagnosticRecordingTransitions
import com.ruben.launcherruby.core.diagnostics.recording.RecordingTransitionCoordinator
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.features.music.MusicManager
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.common.AlertUtils
import com.ruben.launcherruby.ui.home.dashboard.HomeDashboardCoordinator
import com.ruben.launcherruby.ui.home.dashboard.HomePerformanceSafetyController
import com.ruben.launcherruby.ui.home.memory.HomeMemoryOptimizerController
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeDockControllerTest {

    @Test
    fun protectedPackagesAndFeedbackRemainSafeAfterDetach() {
        val app = RuntimeEnvironment.getApplication()
        val scope = CoroutineScope(SupervisorJob())
        val musicManager = mockk<MusicManager>(relaxed = true) {
            every { state } returns MutableStateFlow(MusicManager.MusicState())
        }
        val viewModel = mockk<HomeViewModel>(relaxed = true) {
            every { this@mockk.musicManager } returns musicManager
        }
        val home = mockk<HomeActivity>(relaxed = true) {
            every { applicationContext } returns app
            every { packageName } returns app.packageName
            every { homeScope } returns scope
            every { prefs } returns app.getSharedPreferences("dock-test", 0)
            every { profilePrefs } returns ProfilePrefsManager(app)
            every { this@mockk.viewModel } returns viewModel
        }

        val controller = HomeDockController(home)
        val optimizer = controller.memoryOptimizerController
        assertTrue(controller.memoryOptimizationProtectedPackages().isNotEmpty())

        mockkObject(AlertUtils)
        try {
            controller.detach()
            assertEquals(emptySet<String>(), controller.memoryOptimizationProtectedPackages())
            val feedbackField = HomeMemoryOptimizerController::class.java.getDeclaredField("feedback")
                .apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val feedback = feedbackField.get(optimizer) as (String) -> Unit
            feedback("Listo")
            verify(exactly = 1) { AlertUtils.show(app, "Listo", any(), any()) }
        } finally {
            unmockkObject(AlertUtils)
            scope.cancel()
        }
    }

    @Test
    fun requestRecordingTransitionCancelsPriorJobAndGuardsDestroyedHostAfterSuspension() = runTest {
        val app = RuntimeEnvironment.getApplication()
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val safetyController = mockk<HomePerformanceSafetyController>(relaxed = true)
        val dashboardCoordinator = mockk<HomeDashboardCoordinator>(relaxed = true) {
            every { performanceSafetyController } returns safetyController
            every { destructionPrepared } returns false
        }
        val home = mockk<HomeActivity>(relaxed = true) {
            every { applicationContext } returns app
            every { homeScope } returns scope
            every { this@mockk.dashboardCoordinator } returns dashboardCoordinator
            every { isFinishing } returns false
            every { isDestroyed } returns false
        }

        val controller = HomeDockController(home)
        val firstGate = CompletableDeferred<RecordingTransitionCoordinator.Result>()
        val secondGate = CompletableDeferred<RecordingTransitionCoordinator.Result>()
        var callIndex = 0

        mockkObject(DiagnosticRecordingTransitions)
        try {
            coEvery { DiagnosticRecordingTransitions.request(app, any()) } coAnswers {
                if (++callIndex == 1) firstGate.await() else secondGate.await()
            }

            controller.requestRecordingTransition(RecordingTransitionCoordinator.Target.PERFORMANCE)
            val firstJob = controller.recordingJob!!
            controller.requestRecordingTransition(RecordingTransitionCoordinator.Target.STOP_ALL)
            assertTrue(firstJob.isCancelled)

            every { dashboardCoordinator.destructionPrepared } returns true
            secondGate.complete(RecordingTransitionCoordinator.Result.REQUEST_PERMISSION)
            advanceUntilIdle()

            verify(exactly = 0) {
                home.requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), HomeActivity.REQ_CAN_LOG_WRITE_STORAGE)
            }
            verify(exactly = 0) { home.refreshRecordingStateUi() }

            // Also verify detach nulls host and suppresses post-suspension actions.
            every { dashboardCoordinator.destructionPrepared } returns false
            val thirdGate = CompletableDeferred<RecordingTransitionCoordinator.Result>()
            coEvery { DiagnosticRecordingTransitions.request(app, any()) } coAnswers { thirdGate.await() }
            controller.requestRecordingTransition(RecordingTransitionCoordinator.Target.PERFORMANCE)
            controller.detach()
            thirdGate.complete(RecordingTransitionCoordinator.Result.REQUEST_PERMISSION)
            advanceUntilIdle()
            verify(exactly = 0) { home.refreshRecordingStateUi() }
        } finally {
            unmockkObject(DiagnosticRecordingTransitions)
            scope.cancel()
        }
    }
}
