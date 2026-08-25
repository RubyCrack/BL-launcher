package com.ruben.launcherruby.features.music.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class BestEffortCleanupTest {

    @Test
    fun oneBinderFailureDoesNotPreventLaterCleanupActions() {
        val calls = mutableListOf<String>()
        val failure = IllegalStateException("binder unavailable")

        val capturedFailure = BestEffortCleanup.runAll(
            { calls += "native" },
            { calls += "compat"; throw failure },
            { calls += "sessions-listener" }
        )

        assertEquals(listOf("native", "compat", "sessions-listener"), calls)
        assertSame(failure, capturedFailure)
    }
}
