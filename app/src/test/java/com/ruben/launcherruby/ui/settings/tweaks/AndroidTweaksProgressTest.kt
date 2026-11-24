package com.ruben.launcherruby.ui.settings.tweaks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun reviewAndSkipTrackSeparateStepSetsAndMutuallyResolveConflicts() {
        val reviewed = AndroidTweaksProgress(1).reviewCurrent()
        assertTrue("animations" in reviewed.reviewedStepIds)
        assertFalse("animations" in reviewed.skippedStepIds)
        assertEquals(2, reviewed.currentIndex)

        val skipped = AndroidTweaksProgress(2).skipCurrent()
        assertTrue("wifi_scan" in skipped.skippedStepIds)
        assertFalse("wifi_scan" in skipped.reviewedStepIds)
        assertEquals(3, skipped.currentIndex)

        val reReviewed = skipped.copy(currentIndex = 2).reviewCurrent()
        assertTrue("wifi_scan" in reReviewed.reviewedStepIds)
        assertFalse("wifi_scan" in reReviewed.skippedStepIds)
    }

    @Test
    fun normalizedDropsUnknownAndConflictingStepIds() {
        val normalized = AndroidTweaksProgress(
            currentIndex = 0,
            reviewedStepIds = setOf("enable", "unknown"),
            skippedStepIds = setOf("enable", "wifi_scan", "unknown")
        ).normalized()

        assertEquals(setOf("enable"), normalized.reviewedStepIds)
        assertEquals(setOf("wifi_scan"), normalized.skippedStepIds)
    }

    @Test
    fun restartClearsProgress() {
        val restarted = AndroidTweaksProgress(4, setOf("enable", "animations"), setOf("wifi_scan")).restart()
        assertEquals(AndroidTweaksProgress(), restarted)
    }
}
