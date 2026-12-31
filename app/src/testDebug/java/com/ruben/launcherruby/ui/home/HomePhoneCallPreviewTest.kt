package com.ruben.launcherruby.ui.home

import com.ruben.launcherruby.features.phone.CallCardMode
import com.ruben.launcherruby.features.phone.CallCardState
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient
import com.ruben.launcherruby.hardware.jancar.bluetooth.JancarBluetoothClient.BtSnapshot
import com.ruben.launcherruby.ui.settings.KotlinSourceContract
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomePhoneCallPreviewTest {
    @Test fun diagnosticsBindsPreviewOnlyWhenTheBuildEnablesIt() {
        val source = File("src/main/java/com/ruben/launcherruby/ui/settings/SettingsCanLogController.kt").readText()
        val bindings = KotlinSourceContract.methodBody(source, "bindDiagnostics")
        val (enabled, disabled) = KotlinSourceContract.ifBranchesAfter(bindings, "HomePhoneCallPreview.enabled")
        assertEquals(1, KotlinSourceContract.occurrences(enabled, "HomePhoneCallPreview.cycle()"))
        assertEquals(0, KotlinSourceContract.occurrences(disabled, "HomePhoneCallPreview.cycle()"))
        assertEquals(1, KotlinSourceContract.occurrences(disabled, "btnPreviewPhoneCard.setOnClickListener(null)"))
        assertEquals(0, KotlinSourceContract.occurrences(bindings, "JancarBluetoothClient"))
    }

    @Test fun previewCyclesInHomeWithoutChangingBluetoothAndDefersToRealCalls() = runTest {
        val originalBluetoothSnapshot = JancarBluetoothClient.snapshot.value
        val real = MutableStateFlow(BtSnapshot())
        val preview = HomePhoneCallPreview.Presentation(real, backgroundScope)
        val rendered = mutableListOf<CallCardState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            preview.overlay(real.map { CallCardState.from(it.callStatus, it.callNumber, it.callName) })
                .collect { rendered += it }
        }
        runCurrent()
        fun cycle() {
            preview.cycle()
            runCurrent()
            assertSame(originalBluetoothSnapshot, JancarBluetoothClient.snapshot.value)
        }

        assertEquals(CallCardState.HIDDEN, rendered.last())
        cycle()
        assertEquals(CallCardMode.INCOMING, rendered.last().mode)
        cycle()
        assertEquals(CallCardMode.ACTIVE, rendered.last().mode)
        cycle()
        assertEquals(CallCardState.HIDDEN, rendered.last())

        cycle()
        val realCall = CallCardState.from(2, "+358 50 123 4567", "Taller")
        real.value = BtSnapshot(callStatus = 2, callNumber = realCall.secondary, callName = realCall.primary)
        runCurrent()
        assertEquals(realCall, rendered.last())
        cycle()
        assertEquals(realCall, rendered.last())

        real.value = BtSnapshot()
        runCurrent()
        assertEquals(CallCardState.HIDDEN, rendered.last())
    }

    @Test fun realCallDiscardsPreviewWhileHomeHasNoCollector() = runTest {
        val real = MutableStateFlow(BtSnapshot())
        val preview = HomePhoneCallPreview.Presentation(real, backgroundScope)
        preview.cycle()
        real.value = BtSnapshot(callStatus = 1)
        runCurrent()
        real.value = BtSnapshot()
        runCurrent()
        assertEquals(CallCardState.HIDDEN, preview.overlay(real.map {
            CallCardState.from(it.callStatus, it.callNumber, it.callName)
        }).first())
    }
}
