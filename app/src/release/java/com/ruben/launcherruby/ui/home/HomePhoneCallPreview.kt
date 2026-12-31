package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.features.phone.CallCardState
import kotlinx.coroutines.flow.Flow

internal object HomePhoneCallPreview {
    const val enabled = false

    fun overlay(realCalls: Flow<CallCardState>): Flow<CallCardState> = realCalls

    fun cycle() = Unit
}
