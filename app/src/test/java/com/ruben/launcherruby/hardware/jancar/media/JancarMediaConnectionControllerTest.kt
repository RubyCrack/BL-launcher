package com.ruben.launcherruby.hardware.jancar.media

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class JancarMediaConnectionControllerTest {

    @Test fun startsWithoutBinderOrPolling() {
        val controller = JancarMediaConnectionController(
            scope = CoroutineScope(Dispatchers.Unconfined),
            onBinderReady = { true },
            onBinderLost = {},
            onPoll = {},
            onDiagnostic = {}
        )

        assertNull(controller.activeBinder())
        assertFalse(controller.isPollingActive())
    }
}
