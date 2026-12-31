package com.ruben.launcherruby.ui.home.music

import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.features.music.MusicManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRadioWaveControllerTest {
    @Test
    fun disabledAmbientMotionDoesNotStartOrRequestAudioPermission() {
        val port = FakePort().apply {
            currentState = playingState()
            waveMode = "reactive"
            environment = environment.copy(ambientMotionEnabled = false)
        }
        HomeRadioWaveController(port) { port.environment }.onResume()
        assertEquals(listOf("stop", "hide"), port.events)
        assertFalse(port.started)
        assertEquals(0, port.permissionChecks)
        assertEquals(0, port.permissionRequests)
    }

    @Test
    fun disablingAmbientMotionStopsRunningCaptureAndLateEventsCannotRestartIt() {
        val port = FakePort().apply { currentState = playingState() }
        val controller = HomeRadioWaveController(port) { port.environment }
        controller.onResume()
        port.events.clear()
        port.environment = port.environment.copy(ambientMotionEnabled = false)
        controller.gestionar(playingState())
        controller.gestionar(playingState())
        assertFalse(port.started)
        assertEquals(listOf("stop", "hide", "stop", "hide"), port.events)
        port.environment = port.environment.copy(ambientMotionEnabled = true)
        controller.gestionar(playingState())
        assertTrue(port.started)
    }

    @Test
    fun initialManagingAttemptIsDeniedUntilResume() {
        val port = FakePort()
        HomeRadioWaveController(port) { port.environment }
            .gestionar(playingState())

        assertEquals(listOf("stop", "hide"), port.events)
        assertFalse(port.started)
        assertEquals(0, port.permissionChecks)
        assertEquals(0, port.sessionReads)
    }

    @Test
    fun resumeStartsTheCurrentRadioStateWithoutAnotherStateEmission() {
        val port = FakePort().apply { currentState = playingState() }
        val controller = HomeRadioWaveController(port) { port.environment }

        controller.onResume()

        assertEquals(listOf("show", "start:simulated"), port.events)
        assertTrue(port.started)
    }

    @Test
    fun pauseDeniesLatePlayingStateAndStopsTheWaveImmediately() {
        val port = FakePort().apply { currentState = playingState() }
        val controller = HomeRadioWaveController(port) { port.environment }
        controller.onResume()
        port.events.clear()

        controller.detener()
        controller.gestionar(playingState())

        assertEquals(listOf("stop", "hide", "stop", "hide"), port.events)
        assertFalse(port.started)
    }

    @Test
    fun liveReverseChangeDeniesPlayingEventEvenWhenCachedStateWasForward() {
        val port = FakePort().apply { currentState = playingState() }
        val controller = HomeRadioWaveController(port) { port.environment }
        controller.onResume()
        port.events.clear()
        port.environment = port.environment.copy(reverseActive = true)

        controller.gestionar(playingState())

        assertEquals(listOf("stop", "hide"), port.events)
        assertFalse(port.started)
    }

    @Test
    fun reverseExitWhilePausedCannotRestartUntilResume() {
        val port = FakePort().apply {
            currentState = playingState()
            environment = environment.copy(reverseActive = true)
        }
        val controller = HomeRadioWaveController(port) { port.environment }

        controller.onResume()
        controller.detener()
        port.events.clear()
        port.environment = port.environment.copy(reverseActive = false)

        controller.gestionar(playingState())

        assertEquals(listOf("stop", "hide"), port.events)
        assertFalse(port.started)
    }

    @Test
    fun resumeWhileReverseIsActiveFailsClosed() {
        val port = FakePort().apply {
            currentState = playingState()
            environment = environment.copy(reverseActive = true)
        }

        HomeRadioWaveController(port) { port.environment }.onResume()

        assertEquals(listOf("stop", "hide"), port.events)
        assertFalse(port.started)
    }

    @Test
    fun deniedManagingAttemptDoesNotReadPermissionOrAudioSession() {
        val port = FakePort().apply {
            currentState = playingState()
            waveMode = "reactive"
            environment = environment.copy(startupMotionAllowed = false)
        }

        HomeRadioWaveController(port) { port.environment }.onResume()

        assertEquals(listOf("stop", "hide"), port.events)
        assertEquals(0, port.permissionChecks)
        assertEquals(0, port.sessionReads)
        assertEquals(0, port.permissionRequests)
    }

    @Test
    fun repeatedPauseCleanupIsSafeAndNewResumeCanStartAgain() {
        val port = FakePort().apply { currentState = playingState() }
        val controller = HomeRadioWaveController(port) { port.environment }

        controller.onResume()
        controller.detener()
        controller.detener()
        controller.onResume()

        assertEquals(2, port.events.count { it == "show" })
        assertEquals(2, port.events.count { it == "start:simulated" })
    }

    @Test
    fun missingWaveNeverStartsOrSchedulesWork() {
        val port = FakePort().apply {
            waveAvailable = false
            currentState = playingState()
        }

        HomeRadioWaveController(port) { port.environment }.onResume()

        assertTrue(port.events.isEmpty())
        assertEquals(0, port.permissionChecks)
        assertEquals(0, port.sessionReads)
    }

    @Test
    fun offModeAndNonRadioStateStopAndHideWithoutStarting() {
        val offPort = FakePort().apply {
            currentState = playingState()
            waveMode = "off"
        }
        HomeRadioWaveController(offPort) { offPort.environment }.onResume()

        val nonRadioPort = FakePort().apply {
            currentState = playingState()
            radioActive = false
        }
        HomeRadioWaveController(nonRadioPort) { nonRadioPort.environment }.onResume()

        assertEquals(listOf("stop", "hide"), offPort.events)
        assertEquals(listOf("stop", "hide"), nonRadioPort.events)
    }

    @Test
    fun reactivePermissionUsesVisualizerOnlyWhenAlreadyGranted() {
        val denied = FakePort().apply {
            currentState = playingState()
            waveMode = "reactive"
            permissionGranted = false
        }
        HomeRadioWaveController(denied) { denied.environment }.onResume()

        val granted = FakePort().apply {
            currentState = playingState()
            waveMode = "reactive"
            permissionGranted = true
        }
        HomeRadioWaveController(granted) { granted.environment }.onResume()

        assertEquals(listOf("show", "start:simulated", "requestPermission"), denied.events)
        assertEquals(listOf("show", "start:visualizer:7"), granted.events)
        assertEquals(0, granted.permissionRequests)
        assertEquals(1, granted.sessionReads)
    }

    @Test
    fun hotThermalStateStopsAndWarmStateUsesTheReducedFrameBudget() {
        val port = FakePort().apply { currentState = playingState() }
        val controller = HomeRadioWaveController(port) { port.environment }

        controller.setThermalLevel(ThermalLevel.HOT)
        controller.onResume()
        assertEquals(listOf("stop", "hide", "stop", "hide"), port.events)

        port.events.clear()
        controller.setThermalLevel(ThermalLevel.WARM)

        assertEquals(listOf("show", "start:simulated"), port.events)
        assertEquals(50L, port.lastFrameIntervalMs)

        port.events.clear()
        controller.setThermalLevel(ThermalLevel.HOT)
        assertEquals(listOf("stop", "hide"), port.events)

        port.events.clear()
        controller.setThermalLevel(ThermalLevel.NORMAL)
        assertEquals(listOf("show", "start:simulated"), port.events)
        assertEquals(33L, port.lastFrameIntervalMs)
    }

    @Test
    fun thermalRecoveryWhilePausedDoesNotStartWave() {
        val port = FakePort().apply { currentState = playingState() }
        val controller = HomeRadioWaveController(port) { port.environment }

        controller.setThermalLevel(ThermalLevel.HOT)
        controller.setThermalLevel(ThermalLevel.NORMAL)

        assertFalse(port.started)
        assertEquals(listOf("stop", "hide"), port.events)
    }

    @Test
    fun thermalChangesGateGlowAndRestoreItsTemperatureAllowance() {
        val port = FakePort().apply { currentState = playingState() }
        val controller = HomeRadioWaveController(port) { port.environment }
        controller.onResume()

        controller.setThermalLevel(ThermalLevel.WARM)
        assertEquals(false, port.thermalGlowAllowed)
        controller.setThermalLevel(ThermalLevel.HOT)
        assertEquals(false, port.thermalGlowAllowed)
        controller.setThermalLevel(ThermalLevel.NORMAL)
        assertEquals(true, port.thermalGlowAllowed)
    }

    @Test
    fun disabledSystemAnimatorsHideInsteadOfShowingFrozenView() {
        val port = FakePort().apply {
            currentState = playingState()
            animatorsEnabled = false
        }
        val controller = HomeRadioWaveController(port) { port.environment }

        controller.onResume()

        assertFalse(port.started)
        assertEquals(listOf("stop", "hide"), port.events)
    }

    @Test
    fun animatorScaleReenableReevaluatesTheCurrentWaveRequest() {
        val port = FakePort().apply {
            currentState = playingState()
            animatorsEnabled = false
        }
        val controller = HomeRadioWaveController(port) { port.environment }
        assertTrue("scale listener should be installed before the disabled-motion early return", port.scaleChangeCallback != null)
        controller.onResume()
        assertEquals(listOf("stop", "hide"), port.events)

        port.events.clear()
        port.animatorsEnabled = true
        port.scaleChangeCallback?.invoke(true)
        assertEquals(listOf("show", "start:simulated"), port.events)
        assertTrue(port.started)
    }

    @Test
    fun destroyingControllerUnregistersItsScaleCallback() {
        val port = FakePort().apply { currentState = playingState() }
        val controller = HomeRadioWaveController(port) { port.environment }
        controller.onResume()
        assertTrue(port.scaleChangeCallback != null)

        controller.onDestroy()

        assertNull(port.scaleChangeCallback)
        assertFalse(port.started)
    }

    @Test
    fun animatorScaleReenableCannotBypassControllerSuppressionOrStop() {
        val port = FakePort().apply { currentState = playingState() }
        val controller = HomeRadioWaveController(port) { port.environment }
        controller.onResume()

        port.events.clear()
        port.animatorsEnabled = false
        port.scaleChangeCallback?.invoke(false)
        assertEquals(listOf("stop", "hide"), port.events)

        port.events.clear()
        port.animatorsEnabled = true
        port.environment = port.environment.copy(hostAvailable = false)
        port.scaleChangeCallback?.invoke(true)
        assertEquals(listOf("stop", "hide"), port.events)
        assertFalse(port.started)

        port.events.clear()
        port.environment = port.environment.copy(hostAvailable = true, reverseActive = true)
        port.scaleChangeCallback?.invoke(true)
        assertEquals(listOf("stop", "hide"), port.events)
        assertFalse(port.started)

        controller.detener()
        port.events.clear()
        port.environment = port.environment.copy(reverseActive = false)
        port.scaleChangeCallback?.invoke(true)
        assertEquals(listOf("stop", "hide"), port.events)
        assertFalse(port.started)
    }

    @Test
    fun startupSpeedAndHostSuppressionAllFailClosed() {
        listOf(
            HomeRadioWaveController.Environment(startupMotionAllowed = false),
            HomeRadioWaveController.Environment(suppressedBySpeed = true),
            HomeRadioWaveController.Environment(hostAvailable = false)
        ).forEach { deniedEnvironment ->
            val port = FakePort().apply {
                currentState = playingState()
                environment = deniedEnvironment
            }

            HomeRadioWaveController(port) { port.environment }.onResume()

            assertEquals(listOf("stop", "hide"), port.events)
            assertFalse(port.started)
        }
    }

    @Test
    fun pausedRadioMetadataKeepsOneGraceWindowAndPlayingCancelsIt() {
        val port = FakePort().apply { currentState = playingState() }
        val controller = HomeRadioWaveController(port) { port.environment }
        controller.onResume()
        port.events.clear()

        val paused = MusicManager.MusicState(esRadio = true, reproduciendo = false)
        controller.gestionar(paused)
        controller.gestionar(paused)

        assertEquals(listOf("schedule:1200"), port.events)
        assertEquals(1, port.scheduledCallbacks.size)

        controller.gestionar(playingState())

        assertEquals(listOf("schedule:1200", "cancelGrace", "show", "start:simulated"), port.events)
    }

    @Test
    fun nativeFmWithoutMediaSessionStartsVisualizerWhileInternetRadioPauseDoesNot() {
        val native = FakePort().apply {
            currentState = MusicManager.MusicState(esRadio = true, reproduciendo = false)
            nativeRadioSourceActive = true
            waveMode = "reactive"
            permissionGranted = true
        }
        HomeRadioWaveController(native) { native.environment }.onResume()
        assertEquals(listOf("show", "start:visualizer:7"), native.events)

        val internet = FakePort().apply {
            currentState = MusicManager.MusicState(esRadio = true, reproduciendo = false)
            waveMode = "reactive"
            permissionGranted = true
        }
        HomeRadioWaveController(internet) { internet.environment }.onResume()
        assertEquals(listOf("schedule:1200"), internet.events)
    }

    @Test
    fun graceExpiryConsultsLatestRadioAndPlayingState() {
        val port = FakePort().apply { currentState = playingState() }
        val controller = HomeRadioWaveController(port) { port.environment }
        controller.onResume()
        port.events.clear()
        controller.gestionar(MusicManager.MusicState(esRadio = true, reproduciendo = false))
        val callback = port.scheduledCallbacks.single()

        port.currentState = MusicManager.MusicState(esRadio = true, reproduciendo = false)
        callback.invoke()

        assertEquals(listOf("schedule:1200", "stop", "hide"), port.events)
    }

    @Test
    fun canceledGraceCallbackCannotStopAnewResumedWave() {
        val port = FakePort().apply { currentState = playingState() }
        val controller = HomeRadioWaveController(port) { port.environment }
        controller.onResume()
        controller.gestionar(MusicManager.MusicState(esRadio = true, reproduciendo = false))
        val staleCallback = port.scheduledCallbacks.single()

        controller.detener()
        port.currentState = playingState()
        controller.onResume()
        // New session is inside its own grace window; an old expiry must not shorten it.
        port.currentState = MusicManager.MusicState(reproduciendo = false)
        controller.gestionar(port.currentState)
        port.events.clear()
        staleCallback.invoke()

        assertTrue(port.started)
        assertTrue(port.events.isEmpty())
    }

    @Test
    fun reverseSuppressionCancelsGraceAndCanRecoverWhenForward() {
        val port = FakePort().apply { currentState = playingState() }
        val controller = HomeRadioWaveController(port) { port.environment }
        controller.onResume()
        controller.gestionar(MusicManager.MusicState(reproduciendo = false))
        port.events.clear()

        port.environment = port.environment.copy(reverseActive = true)
        controller.gestionar(playingState())
        assertEquals(listOf("cancelGrace", "stop", "hide"), port.events)
        assertFalse(port.started)

        port.environment = port.environment.copy(reverseActive = false)
        controller.gestionar(playingState())
        assertTrue(port.started)
    }

    @Test
    fun powerCleanupReleasesCaptureAndOneWakeRefreshRestartsTheSameFmSession() {
        val port = FakePort().apply {
            nativeRadioSourceActive = true
            waveMode = "reactive"
            permissionGranted = true
        }
        val controller = HomeRadioWaveController(port) { port.environment }
        controller.onResume()
        assertTrue(port.started)
        port.events.clear()

        controller.ocultar()
        assertFalse(port.started)
        controller.gestionar(port.currentState)

        assertEquals(listOf("stop", "hide", "show", "start:visualizer:7"), port.events)
    }

    @Test
    fun pausedReactiveCallbackCannotReadSessionOrRequestPermission() {
        for (permissionGranted in listOf(false, true)) {
            val port = FakePort().apply { currentState = playingState() }
            val controller = HomeRadioWaveController(port) { port.environment }
            controller.onResume()
            controller.detener()
            port.waveMode = "reactive"
            port.permissionGranted = permissionGranted
            controller.gestionar(playingState())
            assertEquals(0, port.sessionReads)
            assertEquals(0, port.permissionRequests)
            assertEquals(0, port.permissionChecks)
            assertFalse(port.started)
        }
    }

    private fun playingState() = MusicManager.MusicState(esRadio = true, reproduciendo = true)

    private class FakePort : HomeRadioWavePort {
        var environment = HomeRadioWaveController.Environment(
            hostAvailable = true,
            startupMotionAllowed = true,
            reverseActive = false,
            suppressedBySpeed = false
        )
        var currentState = MusicManager.MusicState()
        var waveAvailable = true
        var radioActive = true
        var nativeRadioSourceActive = false
        var waveMode = "simulated"
        var animatorsEnabled = true
        var permissionGranted = false
        var sessionId = 7
        var permissionChecks = 0
        var sessionReads = 0
        var permissionRequests = 0
        var lastFrameIntervalMs = 0L
        var thermalGlowAllowed: Boolean? = null
        var started = false
        var scaleChangeCallback: ((Boolean) -> Unit)? = null
        val events = mutableListOf<String>()
        val scheduledCallbacks = mutableListOf<() -> Unit>()

        override fun currentMusicState(): MusicManager.MusicState = currentState
        override fun isWaveAvailable(): Boolean = waveAvailable
        override fun isRadioActive(): Boolean = radioActive
        override fun isNativeRadioSourceActive(): Boolean = nativeRadioSourceActive
        override fun waveMode(): String = waveMode
        override fun hasAudioPermission(): Boolean {
            permissionChecks++
            return permissionGranted
        }
        override fun audioSessionId(): Int {
            sessionReads++
            return sessionId
        }
        override fun requestAudioPermissionOnce() {
            permissionRequests++
            events += "requestPermission"
        }
        override fun show() {
            events += "show"
        }
        override fun hide() {
            events += "hide"
            started = false
        }
        override fun stop() {
            events += "stop"
            started = false
        }
        override fun setFrameIntervalMs(intervalMs: Long) {
            lastFrameIntervalMs = intervalMs
        }
        override fun setThermalGlowAllowedByTemperature(allowed: Boolean) {
            thermalGlowAllowed = allowed
        }
        override fun areAnimatorsEnabled(): Boolean = animatorsEnabled
        override fun startSimulated() {
            events += "start:simulated"
            started = true
        }
        override fun startVisualizer(audioSessionId: Int) {
            events += "start:visualizer:$audioSessionId"
            started = true
        }
        override fun scheduleDelayedStop(delayMs: Long, onExpired: () -> Unit) {
            events += "schedule:$delayMs"
            scheduledCallbacks += onExpired
        }
        override fun cancelDelayedStop() {
            events += "cancelGrace"
        }
        override fun setAnimatorScaleChangeListener(listener: ((Boolean) -> Unit)?) {
            scaleChangeCallback = listener
        }
    }
}
