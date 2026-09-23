package com.ruben.launcherruby.ui.legal

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegalNoticePolicyTest {
    @Test fun freshInstallWithoutAcknowledgementShowsNotice() {
        assertTrue(LegalNoticePolicy.shouldShow(false, 100L, 100L))
    }

    @Test fun acknowledgementSurvivesLaterLaunches() {
        assertFalse(LegalNoticePolicy.shouldShow(true, 100L, 100L))
    }

    @Test fun existingInstallDoesNotAcquireDialogAfterUpgrade() {
        assertFalse(LegalNoticePolicy.shouldShow(false, 100L, 200L))
    }

    @Test fun unknownInstallHistoryDoesNotInterruptStartup() {
        assertFalse(LegalNoticePolicy.shouldShow(false, 0L, 0L))
    }
}
