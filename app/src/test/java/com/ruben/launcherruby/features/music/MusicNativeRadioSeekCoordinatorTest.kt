package com.ruben.launcherruby.features.music

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicNativeRadioSeekCoordinatorTest {

    @Test
    fun `immediate binder rejection falls back once`() {
        val fixture = Fixture(requestAccepted = false, serviceLaunched = false)

        fixture.coordinator.seek(forward = true, originalController = "controller")
        fixture.drainMain()

        assertEquals(listOf(true), fixture.serviceStarts)
        assertEquals(listOf(true to "controller"), fixture.controllerFallbacks)
        assertEquals(1, fixture.feedbackStarts)
    }

    @Test
    fun `async failure posts fallback and accepted request does not`() {
        val failure = Fixture(requestAccepted = true)
        failure.coordinator.seek(forward = false, originalController = "controller")
        failure.failRequest()
        assertTrue(failure.mainQueue.isNotEmpty())
        failure.drainMain()
        assertEquals(listOf(false), failure.serviceStarts)

        val success = Fixture(requestAccepted = true)
        success.coordinator.seek(forward = true, originalController = "controller")
        success.drainMain()
        assertTrue(success.serviceStarts.isEmpty())
        assertTrue(success.controllerFallbacks.isEmpty())
    }

    @Test
    fun `stale generation source session or profile aborts fallback at main execution`() {
        val fixtures = listOf(
            Fixture().also { fixture ->
                fixture.coordinator.seek(forward = true, originalController = "controller")
                fixture.failRequest()
                fixture.live = fixture.live.copy(lifecycleGeneration = 2L)
            },
            Fixture().also { fixture ->
                fixture.coordinator.seek(forward = true, originalController = "controller")
                fixture.failRequest()
                fixture.live = fixture.live.copy(mediaSource = 2)
            },
            Fixture().also { fixture ->
                fixture.coordinator.seek(forward = true, originalController = "controller")
                fixture.failRequest()
                fixture.live = fixture.live.copy(sessionToken = "new-session")
            },
            Fixture().also { fixture ->
                fixture.coordinator.seek(forward = true, originalController = "controller")
                fixture.failRequest()
                fixture.live = fixture.live.copy(profileId = "RUBEN")
            }
        )

        fixtures.forEach { fixture ->
            fixture.drainMain()
            assertTrue(fixture.serviceStarts.isEmpty())
            assertTrue(fixture.controllerFallbacks.isEmpty())
        }
    }

    @Test
    fun `queued callback is revalidated after release and restart`() {
        val fixture = Fixture()
        fixture.coordinator.seek(forward = true, originalController = "old-controller")
        fixture.failRequest()
        fixture.live = fixture.live.copy(lifecycleGeneration = 2L)
        fixture.drainMain()

        assertTrue(fixture.serviceStarts.isEmpty())
        assertTrue(fixture.controllerFallbacks.isEmpty())
    }

    @Test
    fun `sleep and a complete power cycle retire radio seek and its fallback`() {
        val fixture = Fixture()
        fixture.live = fixture.live.copy(powerAwake = false, powerRevision = 1L)
        fixture.coordinator.seek(forward = true, originalController = "controller")
        assertTrue(fixture.requestCalls.isEmpty())
        assertEquals(0, fixture.feedbackStarts)

        fixture.live = fixture.live.copy(powerAwake = true)
        fixture.coordinator.seek(forward = true, originalController = "controller")
        fixture.failRequest()
        fixture.live = fixture.live.copy(powerRevision = 2L)
        fixture.drainMain()
        assertTrue(fixture.serviceStarts.isEmpty())
        assertTrue(fixture.controllerFallbacks.isEmpty())
    }

    @Test
    fun `duplicate failures and sync reject plus callback are consumed once`() {
        val duplicate = Fixture(requestAccepted = true)
        duplicate.coordinator.seek(forward = true, originalController = "controller")
        duplicate.failRequest()
        duplicate.failRequest()
        duplicate.drainMain()
        assertEquals(1, duplicate.serviceStarts.size)

        val syncAndCallback = Fixture(requestAccepted = false, callbackOnReject = true)
        syncAndCallback.coordinator.seek(forward = false, originalController = "controller")
        syncAndCallback.drainMain()
        assertEquals(1, syncAndCallback.serviceStarts.size)
    }

    @Test
    fun `new request supersedes obsolete failure`() {
        val fixture = Fixture(requestAccepted = true, serviceLaunched = false)
        fixture.coordinator.seek(forward = true, originalController = "old-controller")
        fixture.failRequest()
        fixture.coordinator.seek(forward = false, originalController = "new-controller")
        fixture.drainMain()

        assertTrue(fixture.serviceStarts.isEmpty())
        fixture.failRequest()
        fixture.drainMain()
        assertEquals(listOf(false), fixture.serviceStarts)
        assertEquals(listOf(false to "new-controller"), fixture.controllerFallbacks)
    }

    @Test
    fun `service failure falls back to captured controller only when still valid`() {
        val fixture = Fixture(requestAccepted = false, serviceLaunched = false)
        fixture.coordinator.seek(forward = true, originalController = "original")
        fixture.drainMain()
        assertEquals(listOf(true), fixture.serviceStarts)
        assertEquals(listOf(true to "original"), fixture.controllerFallbacks)

        val changedDuringService = Fixture(requestAccepted = false, serviceLaunched = false)
        changedDuringService.onServiceStart = { changedDuringService.live = changedDuringService.live.copy(profileId = "RUBEN") }
        changedDuringService.coordinator.seek(forward = true, originalController = "original")
        changedDuringService.drainMain()
        assertTrue(changedDuringService.controllerFallbacks.isEmpty())
    }

    @Test
    fun `null controller still permits service fallback`() {
        val serviceSuccess = Fixture(requestAccepted = false, serviceLaunched = true)
        serviceSuccess.coordinator.seek(forward = true, originalController = null)
        serviceSuccess.drainMain()
        assertEquals(listOf(true), serviceSuccess.serviceStarts)
        assertTrue(serviceSuccess.controllerFallbacks.isEmpty())

        val serviceFailure = Fixture(requestAccepted = false, serviceLaunched = false)
        serviceFailure.coordinator.seek(forward = true, originalController = null)
        serviceFailure.drainMain()
        assertTrue(serviceFailure.controllerFallbacks.isEmpty())
    }

    private class Fixture(
        private val requestAccepted: Boolean = true,
        private val callbackOnReject: Boolean = false,
        private val serviceLaunched: Boolean = true
    ) {
        var live = MusicNativeRadioSeekSnapshot(
            lifecycleGeneration = 1L,
            mediaSource = 1,
            sessionToken = "session",
            profileId = "PAPA",
            powerAwake = true,
            powerRevision = 0L
        )
        val mainQueue = ArrayDeque<() -> Unit>()
        val serviceStarts = mutableListOf<Boolean>()
        val controllerFallbacks = mutableListOf<Pair<Boolean, String?>>()
        val requestCalls = mutableListOf<Boolean>()
        var feedbackStarts = 0
        var onServiceStart: (() -> Unit)? = null
        private var failureCallback: (() -> Unit)? = null

        val coordinator = MusicNativeRadioSeekCoordinator<String>(
            currentSnapshot = { live },
            postToMain = { mainQueue.addLast(it) },
            beginSeekFeedback = { feedbackStarts++ },
            requestSeek = { forward, onFailure ->
                requestCalls += forward
                failureCallback = onFailure
                if (!requestAccepted && callbackOnReject) onFailure()
                requestAccepted
            },
            startFmService = { forward ->
                serviceStarts += forward
                onServiceStart?.invoke()
                serviceLaunched
            },
            fallbackToController = { forward: Boolean, controller: String? ->
                controllerFallbacks += forward to controller
            }
        )

        fun failRequest() {
            failureCallback?.invoke()
        }

        fun drainMain() {
            while (mainQueue.isNotEmpty()) mainQueue.removeFirst().invoke()
        }
    }
}
