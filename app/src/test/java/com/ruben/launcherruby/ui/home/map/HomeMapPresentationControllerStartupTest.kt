package com.ruben.launcherruby.ui.home.map

import android.app.Application
import android.widget.FrameLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.features.maps.MapDiagnostics
import com.ruben.launcherruby.ui.activities.HomeActivity
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomeMapPresentationControllerStartupTest {

    @Test
    fun initializeIfSafeEnforcesPreconditionsBeforeProceeding() {
        val context = RuntimeEnvironment.getApplication()
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var finishing = false
        var destroyed = false
        val home = mockk<HomeActivity>(relaxed = true) {
            every { applicationContext } returns context
            every { homeScope } returns testScope
            every { isFinishing } answers { finishing }
            every { isDestroyed } answers { destroyed }
        }
        val lifecycle = LifecycleRegistry(home)
        every { home.lifecycle } returns lifecycle

        val controller = HomeMapPresentationController {
            MapDiagnostics.Environment(
                apiKeyPresent = true,
                playServicesOk = true,
                playServicesStatus = "OK",
                internetLikelyOk = true
            )
        }
        try {
            controller.attach(
                activity = home,
                root = FrameLayout(context),
                dashboardType = "performance",
                cardMapEnabled = false,
                inflateCardMap = { false },
                onPanelBound = {},
                onMapSubmitted = {},
                onPhase = { _, _ -> },
                onInitialized = {},
                motionAllowed = { false },
                thermalLevel = { ThermalLevel.NORMAL },
                radarRecords = { emptyList() },
                applyMotion = {}
            )

            // Missing firstFrameReached / initializationPending / STARTED lifecycle.
            assertFalse(controller.initializeIfSafe())

            setFlag(controller, "firstFrameReached", true)
            setFlag(controller, "initializationPending", true)
            lifecycle.currentState = Lifecycle.State.CREATED
            assertFalse(controller.initializeIfSafe())

            lifecycle.currentState = Lifecycle.State.STARTED
            finishing = true
            assertFalse(controller.initializeIfSafe())

            finishing = false
            destroyed = true
            assertFalse(controller.initializeIfSafe())

            destroyed = false
            setFlag(controller, "initializationPending", false)
            assertFalse(controller.initializeIfSafe())

            setFlag(controller, "initializationPending", true)
            assertTrue(controller.initializeIfSafe())
            // Second attempt is rejected because initializationPending was consumed.
            assertFalse(controller.initializeIfSafe())
        } finally {
            controller.detach()
            testScope.cancel()
        }
    }

    private fun setFlag(controller: HomeMapPresentationController, name: String, value: Boolean) {
        HomeMapPresentationController::class.java.getDeclaredField(name)
            .apply { isAccessible = true }
            .setBoolean(controller, value)
    }
}
