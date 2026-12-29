package com.ruben.launcherruby.ui.home.profile

import android.app.Activity
import android.app.Application
import android.widget.FrameLayout
import android.widget.ImageView
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.safety.DrivingActionSignals
import com.ruben.launcherruby.core.safety.DrivingState
import com.ruben.launcherruby.ui.common.AlertUtils
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.spyk
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeProfileSwitchControllerContractTest {

    @Test
    fun bindsTapTargetSeparatelyWhileRenderingFallbackIntoAvatar() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val avatar = ImageView(activity)
        val tapTarget = FrameLayout(activity).apply { addView(avatar) }
        try {
            val controller = HomeProfileSwitchController(activity, ProfilePrefsManager(activity), scope)
            controller.bind(button = avatar, tapTarget = tapTarget)

            assertNotNull(avatar.drawable)
            assertTrue(tapTarget.hasOnClickListeners())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun switchProfilePassesApplicationContextToAlertUtilsBeforeRecreate() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val rawActivity = Robolectric.buildActivity(Activity::class.java).create().get()
        val appContext = rawActivity.applicationContext
        val expectedMessage = rawActivity.getString(
            R.string.perfil_cambiado,
            rawActivity.getString(R.string.nombre_ruben_default)
        )
        val activity = spyk(rawActivity)
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        mockkObject(DispatcherProvider)
        mockkObject(DrivingActionSignals)
        mockkObject(AlertUtils)
        try {
            every { DispatcherProvider.main } returns dispatcher
            every { DispatcherProvider.storage } returns dispatcher
            every { DrivingActionSignals.currentState() } returns DrivingState.STOPPED

            val controller = HomeProfileSwitchController(activity, ProfilePrefsManager(activity), scope)
            controller.toggleProfile()
            advanceUntilIdle()

            verify(exactly = 1) {
                AlertUtils.show(
                    appContext,
                    expectedMessage,
                    any(),
                    any()
                )
            }
            verify(exactly = 1) { activity.recreate() }
        } finally {
            unmockkObject(AlertUtils)
            unmockkObject(DrivingActionSignals)
            unmockkObject(DispatcherProvider)
            scope.cancel()
            Dispatchers.resetMain()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun closeCancelsInFlightSwitchProfile() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        var switched = 0
        mockkObject(DispatcherProvider)
        mockkObject(DrivingActionSignals)
        try {
            every { DispatcherProvider.main } returns dispatcher
            every { DispatcherProvider.storage } returns dispatcher
            every { DrivingActionSignals.currentState() } returns DrivingState.STOPPED

            val controller = HomeProfileSwitchController(
                activity,
                ProfilePrefsManager(activity),
                scope,
                onProfileSwitched = { switched++ }
            )
            controller.toggleProfile()
            controller.close()
            advanceUntilIdle()

            assertTrue(switched == 0)
        } finally {
            unmockkObject(DrivingActionSignals)
            unmockkObject(DispatcherProvider)
            scope.cancel()
            Dispatchers.resetMain()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        }
    }
}
