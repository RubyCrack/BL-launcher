package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.features.phone.CallCardMode
import com.ruben.launcherruby.features.phone.CallCardState
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.ui.views.AnimatedGradientAnimationPolicy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.coroutines.CoroutineContext

class HomePhoneCardControllerTest {
    @Test fun disabledMusicStaysHiddenAcrossCallsAndPreferenceRefresh() {
        val phone = io.mockk.mockk<android.view.View>(relaxed = true)
        val music = io.mockk.mockk<android.view.View>(relaxed = true)
        val visibility = mutableListOf<Int>()
        io.mockk.every { music.visibility } answers { visibility.lastOrNull() ?: android.view.View.VISIBLE }
        io.mockk.every { music.visibility = any() } answers { visibility += firstArg<Int>() }
        val calls = MutableStateFlow(hidden())
        var enabled = false
        var visibilityChanges = 0
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = HomePhoneCardController(
            phoneWidgetProvider = { phone }, musicWidgetProvider = { music }, animatedBgProvider = { null },
            statusProvider = { null }, primaryProvider = { null }, secondaryProvider = { null },
            themeNameProvider = { null }, motionAmbientProvider = { false },
            thermalLevelProvider = { ThermalLevel.NORMAL }, motionSuppressedBySpeedProvider = { false },
            callStates = { calls }, showMusicWidget = { enabled },
            onMusicVisibilityChanged = { visibilityChanges++ }
        )
        try {
            controller.refreshVisibility()
            controller.start(scope)
            calls.value = active()
            calls.value = hidden()
            controller.refreshVisibility()
            assertEquals(listOf(android.view.View.GONE), visibility)
            assertEquals(1, visibilityChanges)
            enabled = true
            controller.refreshVisibility()
            assertEquals(listOf(android.view.View.GONE, android.view.View.VISIBLE), visibility)
            calls.value = active()
            assertEquals(listOf(android.view.View.GONE, android.view.View.VISIBLE, android.view.View.GONE), visibility)
            assertEquals(3, visibilityChanges)
        } finally { scope.cancel() }
    }

    @Test fun unrelatedBluetoothUpdatesDoNotRenderTheSameCallState() {
        val snapshots = MutableStateFlow(JancarBluetoothClient.BtSnapshot(callStatus = 0))
        withFixture(Fixture(source = {
            snapshots.map { CallCardState.from(it.callStatus, it.callNumber, it.callName) }
        })) { f ->
            f.controller.start(f.scope)
            assertEquals(1, f.renderReads)
            snapshots.value = snapshots.value.copy(connStatus = 2, lastSampleAtMs = 1L)
            snapshots.value = snapshots.value.copy(a2dpConnected = true, lastSampleAtMs = 2L)
            snapshots.value = snapshots.value.copy(battery = 80, lastSampleAtMs = 3L)
            snapshots.value = snapshots.value.copy(lastSampleAtMs = 4L)
            assertEquals(1, f.renderReads)
        }
    }

    @Test fun eachVisibleCallFieldAndHangupRenderImmediately() {
        val snapshots = MutableStateFlow(JancarBluetoothClient.BtSnapshot(callStatus = 0))
        withFixture(Fixture(source = {
            snapshots.map { CallCardState.from(it.callStatus, it.callNumber, it.callName) }
        })) { f ->
            f.controller.start(f.scope)
            snapshots.value = snapshots.value.copy(callStatus = 1, callName = "Caller", callNumber = "123")
            assertEquals(2, f.renderReads)
            snapshots.value = snapshots.value.copy(callStatus = 4)
            assertEquals(3, f.renderReads)
            snapshots.value = snapshots.value.copy(callName = "Updated caller")
            assertEquals(4, f.renderReads)
            snapshots.value = snapshots.value.copy(callNumber = "456")
            assertEquals(5, f.renderReads)
            snapshots.value = snapshots.value.copy(callStatus = 0)
            assertEquals(6, f.renderReads)
            f.controller.onResume()
            f.controller.onMotionPolicyChanged()
            assertFalse(f.animating)
        }
    }

    @Test fun restartRendersTheSameCurrentStateAgain() = withFixture { f ->
        f.controller.start(f.scope)
        assertEquals(1, f.renderReads)
        f.controller.stop()
        f.controller.start(f.scope)
        assertEquals(2, f.renderReads)
        f.controller.onResume()
        assertTrue(f.animating)
    }

    @Test fun startBeforeResumeDoesNotAuthorizeMotion() = withFixture { f ->
        f.controller.start(f.scope)
        f.controller.onMotionPolicyChanged()
        assertFalse(f.animating)
        f.controller.onResume()
        assertTrue(f.animating)
    }

    @Test fun resumeBeforeColdSubscriptionAllowsItsCurrentCall() = withFixture { f ->
        f.controller.onResume()
        assertFalse(f.animating)
        f.controller.start(f.scope)
        // Null Android views in this fixture: exercise the same decision called by render.
        f.controller.onMotionPolicyChanged()
        assertTrue(f.animating)
    }

    @Test fun stopRejectsLatePolicyAndFlowEventsOnVisibleAttachedWindow() = withFixture { f ->
        f.showCall()
        assertTrue(f.animating)
        f.controller.stop()
        f.states.value = hidden()
        f.states.value = active()
        f.controller.onMotionPolicyChanged()
        assertFalse(f.animating)
        assertEquals(0, f.states.subscriptionCount.value)
    }

    @Test fun reverseExitWhileStoppedWaitsForNextResume() {
        var reverse = false
        withFixture(Fixture(ambient = { !reverse })) { f ->
            f.showCall()
            reverse = true
            f.controller.onMotionPolicyChanged()
            assertFalse(f.animating)
            f.controller.stop()
            reverse = false
            f.controller.onMotionPolicyChanged()
            assertFalse(f.animating)
            f.controller.start(f.scope)
            f.controller.onResume()
            assertTrue(f.animating)
        }
    }

    @Test fun restartReplaysCurrentHiddenThenActiveStateWithoutNewEmission() = withFixture { f ->
        f.showCall()
        f.controller.stop()
        f.states.value = hidden()
        f.controller.start(f.scope)
        f.controller.onResume()
        f.controller.onMotionPolicyChanged()
        assertFalse(f.animating)
        f.controller.stop()
        f.states.value = active()
        f.controller.start(f.scope)
        f.controller.onResume()
        assertTrue(f.animating)
    }

    @Test fun queuedRestartCannotUsePreviousSessionsVisibleCall() = withFixture { f ->
        f.showCall()
        f.controller.stop()
        f.states.value = hidden()
        val dispatcher = QueuedDispatcher()
        val queuedScope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            f.controller.start(queuedScope)
            f.controller.onResume()
            f.controller.onMotionPolicyChanged()
            assertFalse(f.animating)
            dispatcher.drain()
            f.controller.onMotionPolicyChanged()
            assertFalse(f.animating)
        } finally {
            queuedScope.cancel()
            dispatcher.drain()
        }
    }

    @Test fun duplicateStartKeepsOneSubscriberAndStopReleasesIt() = withFixture { f ->
        f.controller.start(f.scope)
        f.controller.start(f.scope)
        assertEquals(1, f.states.subscriptionCount.value)
        f.controller.stop()
        assertEquals(0, f.states.subscriptionCount.value)
        f.controller.start(f.scope)
        assertEquals(1, f.states.subscriptionCount.value)
    }

    @Test fun destroyIsTerminalForSubscriptionProvidersAndOutput() = withFixture { f ->
        f.showCall()
        f.controller.onDestroy()
        assertEquals(0, f.states.subscriptionCount.value)
        assertFalse(f.animating)
        val calls = f.requests.size
        val reads = f.providerReads
        f.controller.start(f.scope)
        f.controller.onResume()
        f.controller.onMotionPolicyChanged()
        f.controller.stop()
        f.controller.onDestroy()
        assertEquals(calls, f.requests.size)
        assertEquals(reads, f.providerReads)
        assertEquals(0, f.states.subscriptionCount.value)
    }

    @Test fun hostLossStopsMotionAndUnavailableHostCannotSubscribe() {
        var alive = true
        withFixture(Fixture(host = { alive })) { f ->
            f.showCall()
            alive = false
            f.controller.onMotionPolicyChanged()
            assertFalse(f.animating)
            f.controller.stop()
            f.controller.start(f.scope)
            f.controller.onResume()
            assertEquals(0, f.states.subscriptionCount.value)
            assertFalse(f.animating)
        }
    }

    @Test fun scopeCancellationPausesTheBackground() = withFixture { f ->
        f.showCall()
        f.scope.cancel()
        assertEquals(0, f.states.subscriptionCount.value)
        assertFalse(f.animating)
    }

    @Test fun synchronousCompletionDoesNotBlockNextSubscription() {
        var collections = 0
        withFixture(Fixture(source = { flow { collections++ } })) { f ->
            f.controller.start(f.scope)
            f.controller.start(f.scope)
            assertEquals(2, collections)
            f.controller.onResume()
            f.controller.onMotionPolicyChanged()
            assertFalse(f.animating)
        }
    }

    @Test fun stopInsideImmediateLaunchCancelsJobReturnedAfterStop() {
        var subscriptions = 0
        lateinit var controller: HomePhoneCardController
        withFixture(Fixture(source = {
            flow {
                subscriptions++
                try {
                    controller.stop()
                    emit(active())
                    awaitCancellation()
                } finally { subscriptions-- }
            }
        })) { f ->
            controller = f.controller
            f.controller.start(f.scope)
            assertEquals(0, subscriptions)
            assertFalse(f.animating)
        }
    }

    @Test fun canceledScopeDoesNotBlockLaterLiveStart() = withFixture { f ->
        val canceledScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        canceledScope.cancel()
        f.controller.start(canceledScope)
        assertEquals(0, f.states.subscriptionCount.value)
        f.showCall()
        assertEquals(1, f.states.subscriptionCount.value)
        assertTrue(f.animating)
    }

    @Test fun oldFinallyCannotPauseOrClearNewSession() {
        val release = CompletableDeferred<Unit>()
        var factories = 0
        var finished = false
        val states = MutableStateFlow(active())
        withFixture(Fixture(source = {
            if (++factories == 1) flow {
                try { withContext(NonCancellable) { release.await() } }
                finally { finished = true }
            } else states
        })) { f ->
            try {
                f.controller.start(f.scope)
                f.controller.stop()
                f.controller.start(f.scope)
                f.controller.onResume()
                assertTrue(f.animating)
                release.complete(Unit)
                assertTrue(finished)
                assertTrue(f.animating)
                f.controller.onMotionPolicyChanged()
                assertTrue(f.animating)
                assertEquals(1, states.subscriptionCount.value)
            } finally { release.complete(Unit) }
        }
    }

    @Test fun nullPhoneWidgetStopsAndBlocksBackgroundMotion() {
        withFixture(Fixture(phone = null)) { f ->
            f.showCall()
            assertFalse(f.animating)
            f.controller.onMotionPolicyChanged()
            assertFalse(f.animating)
            assertTrue(f.requests.isNotEmpty())
            assertTrue(f.requests.all { !it })
        }
    }

    @Test fun hotThermalStateAndDrivingSuppressionBlockPhoneBackground() {
        var thermal = ThermalLevel.WARM
        var suppressedBySpeed = false
        withFixture(Fixture(thermal = { thermal }, suppressedBySpeed = { suppressedBySpeed })) { f ->
            f.showCall()
            assertTrue(f.animating)

            thermal = ThermalLevel.HOT
            f.controller.onMotionPolicyChanged()
            assertFalse(f.animating)

            thermal = ThermalLevel.NORMAL
            suppressedBySpeed = true
            f.controller.onMotionPolicyChanged()
            assertFalse(f.animating)

            suppressedBySpeed = false
            f.controller.onMotionPolicyChanged()
            assertTrue(f.animating)
        }
    }

    @Test fun pauseStopsMotionButKeepsRenderingIncomingCallsAndHangup() {
        val phone = io.mockk.mockk<android.view.View>(relaxed = true)
        val music = io.mockk.mockk<android.view.View>(relaxed = true)
        var phoneVis = android.view.View.GONE
        var musicVis = android.view.View.VISIBLE
        io.mockk.every { phone.visibility } answers { phoneVis }
        io.mockk.every { phone.visibility = any() } answers { phoneVis = firstArg() }
        io.mockk.every { music.visibility } answers { musicVis }
        io.mockk.every { music.visibility = any() } answers { musicVis = firstArg() }
        val states = MutableStateFlow(hidden())
        val requests = mutableListOf<Boolean>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val controller = HomePhoneCardController(
            phoneWidgetProvider = { phone }, musicWidgetProvider = { music }, animatedBgProvider = { null },
            statusProvider = { null }, primaryProvider = { null }, secondaryProvider = { null },
            themeNameProvider = { null }, motionAmbientProvider = { true },
            thermalLevelProvider = { ThermalLevel.NORMAL }, motionSuppressedBySpeedProvider = { false },
            callStates = { states }, setBackgroundAnimation = { requests += it }
        )
        try {
            controller.start(scope)
            controller.onResume()
            controller.onPause()
            assertFalse(requests.last())

            states.value = CallCardState(CallCardMode.INCOMING, "Caller", "")
            assertEquals(android.view.View.VISIBLE, phoneVis)
            assertEquals(android.view.View.GONE, musicVis)
            assertFalse(requests.last())

            states.value = active()
            assertEquals(android.view.View.VISIBLE, phoneVis)
            assertEquals(android.view.View.GONE, musicVis)
            assertFalse(requests.last())

            states.value = hidden()
            assertEquals(android.view.View.GONE, phoneVis)
            assertEquals(android.view.View.VISIBLE, musicVis)

            states.value = active()
            controller.onResume()
            assertTrue(requests.last())
        } finally { scope.cancel() }
    }

    @Test fun refreshVisibilityFollowsLastStateAndIsNoOpAfterDestroy() {
        val phone = io.mockk.mockk<android.view.View>(relaxed = true)
        val music = io.mockk.mockk<android.view.View>(relaxed = true)
        var musicVis = android.view.View.GONE
        io.mockk.every { phone.visibility } returns android.view.View.VISIBLE
        io.mockk.every { music.visibility } answers { musicVis }
        io.mockk.every { music.visibility = any() } answers { musicVis = firstArg() }
        var visibilityNotifications = 0
        val controller = HomePhoneCardController(
            phoneWidgetProvider = { phone }, musicWidgetProvider = { music }, animatedBgProvider = { null },
            statusProvider = { null }, primaryProvider = { null }, secondaryProvider = { null },
            themeNameProvider = { null }, motionAmbientProvider = { false },
            thermalLevelProvider = { ThermalLevel.NORMAL }, motionSuppressedBySpeedProvider = { false },
            onVisibilityChanged = { visibilityNotifications++ }
        )
        controller.refreshVisibility()
        assertEquals(android.view.View.VISIBLE, musicVis)
        assertEquals(1, visibilityNotifications)

        controller.onDestroy()
        controller.refreshVisibility()
        assertEquals(1, visibilityNotifications)
    }

    private class Fixture(
        source: (() -> Flow<CallCardState>)? = null,
        host: () -> Boolean = { true },
        ambient: () -> Boolean = { true },
        thermal: () -> ThermalLevel = { ThermalLevel.NORMAL },
        suppressedBySpeed: () -> Boolean = { false },
        phone: android.view.View? = io.mockk.mockk(relaxed = true)
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val states = MutableStateFlow(active())
        val requests = mutableListOf<Boolean>()
        var providerReads = 0
        var renderReads = 0
        val animating: Boolean get() = AnimatedGradientAnimationPolicy.shouldAnimate(
            requests.lastOrNull() == true, true, true, true
        )
        val controller = HomePhoneCardController(
            phoneWidgetProvider = { providerReads++; renderReads++; phone }, musicWidgetProvider = { null },
            animatedBgProvider = { null }, statusProvider = { null },
            primaryProvider = { null }, secondaryProvider = { null }, themeNameProvider = { null },
            motionAmbientProvider = { providerReads++; ambient() },
            thermalLevelProvider = { providerReads++; thermal() },
            motionSuppressedBySpeedProvider = { providerReads++; suppressedBySpeed() },
            callStates = { providerReads++; source?.invoke() ?: states },
            setBackgroundAnimation = { requests += it },
            isHostAlive = { providerReads++; host() }
        )
        fun showCall() {
            controller.start(scope)
            controller.onResume()
        }
    }

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) { queue.addLast(block) }
        fun drain() { while (queue.isNotEmpty()) queue.removeFirst().run() }
    }

    private fun withFixture(fixture: Fixture = Fixture(), block: (Fixture) -> Unit) {
        try { block(fixture) } finally { fixture.scope.cancel() }
    }

    private companion object {
        fun active() = CallCardState(CallCardMode.ACTIVE, "Caller", "")
        fun hidden() = CallCardState(CallCardMode.HIDDEN, "", "")
    }
}
