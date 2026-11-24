package com.ruben.launcherruby.ui.settings.tweaks

data class AndroidTweaksProgress(
    val currentIndex: Int = 0,
    val reviewedStepIds: Set<String> = emptySet(),
    val skippedStepIds: Set<String> = emptySet()
) {
    fun normalized(): AndroidTweaksProgress {
        val safeIndex = AndroidTweaksGuidePolicy.normalizedIndex(currentIndex)
        val validIds = AndroidTweaksGuidePolicy.validStepIds
        val safeReviewed = if (reviewedStepIds.all { it in validIds }) {
            reviewedStepIds
        } else {
            reviewedStepIds.filterTo(LinkedHashSet()) { it in validIds }
        }
        val safeSkipped = if (skippedStepIds.all { it in validIds && it !in safeReviewed }) {
            skippedStepIds
        } else {
            skippedStepIds.filterTo(LinkedHashSet()) { it in validIds && it !in safeReviewed }
        }
        return if (safeIndex == currentIndex && safeReviewed === reviewedStepIds && safeSkipped === skippedStepIds) {
            this
        } else {
            copy(currentIndex = safeIndex, reviewedStepIds = safeReviewed, skippedStepIds = safeSkipped)
        }
    }

    fun previous(): AndroidTweaksProgress = copy(currentIndex = (currentIndex - 1).coerceAtLeast(0)).normalized()

    fun next(): AndroidTweaksProgress = copy(currentIndex = currentIndex + 1).normalized()

    fun reviewCurrent(): AndroidTweaksProgress {
        val safe = normalized()
        val stepId = AndroidTweaksGuidePolicy.stepAt(safe.currentIndex).id
        return safe.copy(
            reviewedStepIds = safe.reviewedStepIds + stepId,
            skippedStepIds = safe.skippedStepIds - stepId
        ).next()
    }

    fun skipCurrent(): AndroidTweaksProgress {
        val safe = normalized()
        val stepId = AndroidTweaksGuidePolicy.stepAt(safe.currentIndex).id
        return safe.copy(
            reviewedStepIds = safe.reviewedStepIds - stepId,
            skippedStepIds = safe.skippedStepIds + stepId
        ).next()
    }

    fun restart(): AndroidTweaksProgress = AndroidTweaksProgress()
}
