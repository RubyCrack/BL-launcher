package com.ruben.launcherruby.hardware.canbus.connection

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertNull
import org.junit.Test

class JancarCanBusConnectionControllerTest {

    @Test fun startsWithoutAnActiveBinder() {
        val controller = JancarCanBusConnectionController(
            scope = CoroutineScope(Dispatchers.Unconfined),
            resolveCanBusBinder = { null },
            onBinderReady = { _, _ -> },
            onConnectionChanged = { _, _ -> },
            onDiagnostic = {}
        )

        assertNull(controller.activeBinder())
    }
}
