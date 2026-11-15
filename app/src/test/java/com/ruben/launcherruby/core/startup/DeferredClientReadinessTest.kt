package com.ruben.launcherruby.core.startup

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DeferredClientReadinessTest {
    @Test fun delayedConnectionsBecomeReadyBeforeDeadline() = runTest {
        var ready = false
        launch { delay(300); ready = true }
        assertTrue(awaitDeferredClients({ ready }, 1_000L).isEmpty())
    }

    @Test fun missingServicesFinishAtDeadlineWithoutBecomingReady() = runTest {
        assertEquals(DeferredClientStep.entries.toSet(), awaitDeferredClients({ false }, 5_000L))
        assertEquals(5_000L, testScheduler.currentTime)
    }
}
