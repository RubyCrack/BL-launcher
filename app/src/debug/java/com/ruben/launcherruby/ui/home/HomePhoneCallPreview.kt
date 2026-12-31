package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.features.phone.CallCardMode
import com.ruben.launcherruby.features.phone.CallCardState
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient.BtSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

internal object HomePhoneCallPreview {
    const val enabled = true
    private val preview by lazy {
        Presentation(JancarBluetoothClient.snapshot, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))
    }

    fun overlay(realCalls: Flow<CallCardState>): Flow<CallCardState> = preview.overlay(realCalls)

    fun cycle() = preview.cycle()

    internal class Presentation(
        private val snapshots: StateFlow<BtSnapshot>,
        private val scope: CoroutineScope
    ) {
        private val state = MutableStateFlow(CallCardState.HIDDEN)
        private var resetOnRealCall: Job? = null

        fun overlay(realCalls: Flow<CallCardState>): Flow<CallCardState> =
            combine(realCalls, state) { realCall, preview -> if (realCall.visible) realCall else preview }

        fun cycle() {
            val current = state.value
            val next = if (snapshots.value.isCallActive) CallCardState.HIDDEN else when (current.mode) {
                CallCardMode.HIDDEN -> CallCardState(CallCardMode.INCOMING, "Mamá", "+34600111222")
                CallCardMode.INCOMING -> current.copy(mode = CallCardMode.ACTIVE)
                CallCardMode.ACTIVE, CallCardMode.OUTGOING -> CallCardState.HIDDEN
            }
            state.value = next
            if (!next.visible) {
                resetOnRealCall?.cancel()
                resetOnRealCall = null
            } else if (resetOnRealCall?.isActive != true) {
                // Settings can start a preview before Home has a collector.
                resetOnRealCall = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    snapshots.first { it.isCallActive }
                    state.value = CallCardState.HIDDEN
                }
            }
        }
    }
}
