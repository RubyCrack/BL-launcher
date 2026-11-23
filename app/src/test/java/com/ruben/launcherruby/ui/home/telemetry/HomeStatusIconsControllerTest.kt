package com.ruben.launcherruby.ui.home.telemetry

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.hardware.jancar.bluetooth.BluetoothConnectionResolver
import com.ruben.launcherruby.hardware.jancar.bluetooth.BluetoothConnectionState
import io.mockk.every
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeStatusIconsControllerTest {

    @Test
    fun updateStatusIconsIfNeededDoesNotStampTimestampWhenCannotUpdate() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        owner.lifecycle.currentState = Lifecycle.State.CREATED
        shadowOf(android.os.Looper.getMainLooper()).idleFor(5_000L, TimeUnit.MILLISECONDS)

        mockkObject(DispatcherProvider)
        mockkObject(BluetoothConnectionResolver)
        try {
            every { DispatcherProvider.telemetry } returns dispatcher
            every { BluetoothConnectionResolver.sample(any()) } returns BluetoothConnectionState.OFF

            val sampled = mutableListOf<HomeStatusIconsState>()
            val controller = HomeStatusIconsController(
                context = context,
                prefs = context.getSharedPreferences("status-icons-test", Context.MODE_PRIVATE),
                lifecycleOwner = owner,
                isActivityDestroyed = { false },
                gpsQuality = { null }
            )

            // Called while CREATED and before bindIcons -> must NOT stamp lastStatusIconUpdate.
            controller.updateStatusIconsIfNeeded()
            val lastUpdateField = HomeStatusIconsController::class.java
                .getDeclaredField("lastStatusIconUpdate")
                .apply { isAccessible = true }
            assertEquals(0L, lastUpdateField.getLong(controller))

            // Transition to STARTED, bind callback, and call immediately (< 3s later).
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            controller.bindIcons(gps = null, bluetooth = null, renderStatus = sampled::add)
            advanceUntilIdle()
            val countAfterBind = sampled.size
            assertEquals(1, countAfterBind)

            // Reset lastStatusIconUpdate via invalidate() or simulate CREATED call after invalidate:
            controller.invalidate()
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            controller.updateStatusIconsIfNeeded()
            assertEquals(0L, lastUpdateField.getLong(controller))

            // Now STARTED again within < 3000ms of the rejected call -> must execute!
            owner.lifecycle.currentState = Lifecycle.State.STARTED
            controller.updateStatusIconsIfNeeded()
            advanceUntilIdle()
            assertEquals(2, sampled.size)
            assertEquals(SystemClock.elapsedRealtime(), lastUpdateField.getLong(controller))

            controller.detach()
        } finally {
            unmockkObject(BluetoothConnectionResolver)
            unmockkObject(DispatcherProvider)
            Dispatchers.resetMain()
        }
    }
}
