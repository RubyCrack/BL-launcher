package com.ruben.launcherruby.features.maps

import android.app.Application
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.ui.activities.HomeActivity
import com.ruben.launcherruby.ui.home.map.HomeMapPresentationController
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MapDiagnosticsAttemptContractTest {

    @After
    fun tearDown() {
        MapDiagnostics.beginMapAttempt()
    }

    @Test
    fun beginMapAttemptClearsPriorEvidenceBeforeRecordingFreshReadyState() {
        MapDiagnostics.markMapReady()
        MapDiagnostics.markMapLoaded()
        MapDiagnostics.markFatalError("Stale startup error")

        val stale = MapDiagnostics.snapshot(environment = null)
        assertEquals("Stale startup error", stale.lastError)
        assertTrue(stale.lastErrorFatal)
        assertNotNull(stale.lastMapReadyAgeMs)
        assertNotNull(stale.lastMapLoadedAgeMs)

        MapDiagnostics.beginMapAttempt()
        val reset = MapDiagnostics.snapshot(environment = null)
        assertNull(reset.lastError)
        assertFalse(reset.lastErrorFatal)
        assertNull(reset.lastMapReadyAgeMs)
        assertNull(reset.lastMapLoadedAgeMs)

        MapDiagnostics.markMapReady()
        val ready = MapDiagnostics.snapshot(environment = null)
        assertNotNull(ready.lastMapReadyAgeMs)
        assertNull(ready.lastMapLoadedAgeMs)
    }

    @Test
    fun initializeIfSafeClearsPriorEvidenceAndStaleBannersBeforeInflatingMap() {
        val context = RuntimeEnvironment.getApplication().apply {
            setTheme(R.style.Theme_LauncherRuby)
        }
        val root = FrameLayout(context)
        val fallbackContainer = View(context).apply { id = R.id.mapFallbackContainer }
        val fallbackReason = TextView(context).apply { id = R.id.mapFallbackReason }
        val statusBanner = TextView(context).apply { id = R.id.mapNetworkBanner }
        val startupStatusBanner = TextView(context).apply { id = R.id.mapStartupStatusBanner }
        val autoCenterBanner = TextView(context).apply { id = R.id.mapAutoCenterPausedBanner }
        listOf(
            fallbackContainer,
            fallbackReason,
            statusBanner,
            startupStatusBanner,
            autoCenterBanner
        ).forEach(root::addView)

        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val home = mockk<HomeActivity>(relaxed = true) {
            every { applicationContext } returns context
            every { homeScope } returns testScope
            every { isFinishing } returns false
            every { isDestroyed } returns false
        }
        val lifecycle = LifecycleRegistry(home).apply {
            handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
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
            controller.bind(root)
            MapDiagnostics.markMapReady()
            MapDiagnostics.markMapLoaded()
            MapDiagnostics.markFatalError("Old failure")
            controller.render(MapDiagnostics.snapshot(environment = null))
            assertEquals(View.VISIBLE, fallbackContainer.visibility)

            var verifiedBeforeInflate = false
            controller.attach(
                activity = home,
                root = root,
                dashboardType = "card",
                cardMapEnabled = true,
                inflateCardMap = {
                    val duringAttempt = MapDiagnostics.snapshot(environment = null)
                    assertNull(duringAttempt.lastError)
                    assertFalse(duringAttempt.lastErrorFatal)
                    assertNull(duringAttempt.lastMapReadyAgeMs)
                    assertNull(duringAttempt.lastMapLoadedAgeMs)
                    assertEquals(View.GONE, fallbackContainer.visibility)
                    assertEquals(View.GONE, statusBanner.visibility)
                    verifiedBeforeInflate = true
                    false
                },
                onPanelBound = {},
                onMapSubmitted = {},
                onPhase = { _, _ -> },
                onInitialized = {},
                motionAllowed = { false },
                thermalLevel = { ThermalLevel.NORMAL },
                radarRecords = { emptyList() },
                applyMotion = {}
            )
            HomeMapPresentationController::class.java.getDeclaredField("firstFrameReached")
                .apply { isAccessible = true }.setBoolean(controller, true)
            HomeMapPresentationController::class.java.getDeclaredField("initializationPending")
                .apply { isAccessible = true }.setBoolean(controller, true)

            assertTrue(controller.initializeIfSafe())
            assertTrue(verifiedBeforeInflate)
        } finally {
            controller.detach()
            testScope.cancel()
        }
    }
}
