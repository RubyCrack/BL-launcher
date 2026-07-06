package com.ruben.launcherruby.ui.settings.tweaks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidTweaksProgressTest {

    @Test
    fun navigationStaysInsideTheGuide() {
        val first = AndroidTweaksProgress(currentIndex = 0)
        assertEquals(0, first.previous().currentIndex)

        val last = AndroidTweaksProgress(currentIndex = Int.MAX_VALUE).normalized()
        assertEquals(AndroidTweaksGuidePolicy.steps.lastIndex, last.currentIndex)
        assertEquals(AndroidTweaksGuidePolicy.steps.lastIndex, last.next().currentIndex)
    }

    @Test
    fun completingOrSkippingRecordsReviewWithoutClaimingAChange() {
        val completed = AndroidTweaksProgress(1).reviewCurrent()
        assertTrue("animations" in completed.reviewedStepIds)
        assertEquals(2, completed.currentIndex)

        val skipped = AndroidTweaksProgress(2).skipCurrent()
        assertTrue("wifi_scan" in skipped.reviewedStepIds)
        assertEquals(3, skipped.currentIndex)
    }

    @Test
    fun restartClearsProgress() {
        val restarted = AndroidTweaksProgress(4, setOf("enable", "animations")).restart()
        assertEquals(AndroidTweaksProgress(), restarted)
    }
}
