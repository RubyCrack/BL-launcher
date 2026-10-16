package com.ruben.launcherruby.features.music.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoResumeReturnPolicyTest {




    @Test fun readinessReturnReplacesGeneralReturn() {
        assertTrue(
            AutoResumeReturnPolicy.shouldReplace(
                current = AutoResumeReturnPolicy.Priority.GENERAL,
                incoming = AutoResumeReturnPolicy.Priority.READINESS
            )
        )
    }

    @Test fun generalReturnCannotReplaceReadinessReturn() {
        assertFalse(
            AutoResumeReturnPolicy.shouldReplace(
                current = AutoResumeReturnPolicy.Priority.READINESS,
                incoming = AutoResumeReturnPolicy.Priority.GENERAL
            )
        )
    }

    @Test fun returnCanBeScheduledWhenNoTimerExists() {
        assertTrue(
            AutoResumeReturnPolicy.shouldReplace(
                current = null,
                incoming = AutoResumeReturnPolicy.Priority.GENERAL
            )
        )
    }
}
