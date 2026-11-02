package com.ruben.launcherruby.core.updater

import android.app.Application
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class OtaStartupCheckGuardTest {
    @Test fun startupCheckCannotReplaceManualStateOrChangedChannel() = runBlocking {
        @Suppress("UNCHECKED_CAST")
        val state = OtaUpdater.javaClass.getDeclaredField("mutableState").apply { isAccessible = true }
            .get(null) as MutableStateFlow<OtaState>
        val previous = state.value
        val previousChannel = OtaUpdater.channel
        try {
            state.value = OtaState()
            assertTrue(OtaUpdater.selectChannel(OtaChannel.STABLE))
            for (phase in listOf(OtaState.Phase.AVAILABLE, OtaState.Phase.PAUSED, OtaState.Phase.READY)) {
                state.value = OtaState(phase)
                assertNull(OtaUpdater.check(RuntimeEnvironment.getApplication(), OtaChannel.STABLE))
                assertEquals(phase, state.value.phase)
            }
            state.value = OtaState()
            assertTrue(OtaUpdater.selectChannel(OtaChannel.BETA))
            assertNull(OtaUpdater.check(RuntimeEnvironment.getApplication(), OtaChannel.STABLE))
            assertEquals(OtaState.Phase.IDLE, state.value.phase)
        } finally {
            state.value = OtaState()
            OtaUpdater.selectChannel(previousChannel)
            state.value = previous
        }
    }
}
