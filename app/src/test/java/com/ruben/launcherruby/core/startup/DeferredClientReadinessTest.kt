package com.ruben.launcherruby.core.startup

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DeferredClientReadinessTest {
    @Test fun delayedConnectionsBecomeReadyBeforeDeadline() = runBlocking {
        var ready = false
        launch { delay(10); ready = true }
        assertTrue(awaitDeferredClients({ ready }, 1000L).isEmpty())
    }

    @Test fun missingServicesFinishAtDeadlineWithoutBecomingReady() = runBlocking {
        assertEquals(DeferredClientStep.entries.toSet(), awaitDeferredClients({ false }, 20L))
    }
}
