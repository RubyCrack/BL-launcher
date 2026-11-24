package com.ruben.launcherruby.ui.legal

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegalNoticeControllerTest {
    @Test fun freshInstallWithoutAcknowledgementShowsNotice() {
        assertTrue(LegalNoticeController.shouldShow(false, 100L, 100L))
    }

    @Test fun acknowledgementSurvivesLaterLaunches() {
        assertFalse(LegalNoticeController.shouldShow(true, 100L, 100L))
    }

    @Test fun existingInstallDoesNotAcquireDialogAfterUpgrade() {
        assertFalse(LegalNoticeController.shouldShow(false, 100L, 200L))
    }

    @Test fun unknownInstallHistoryDoesNotInterruptStartup() {
        assertFalse(LegalNoticeController.shouldShow(false, 0L, 0L))
    }
}
