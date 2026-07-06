package com.ruben.launcherruby.ui.settings.tweaks

data class AndroidTweaksProgress(
    val currentIndex: Int = 0,
    val reviewedStepIds: Set<String> = emptySet()
) {
    fun normalized(): AndroidTweaksProgress = copy(
        currentIndex = AndroidTweaksGuidePolicy.normalizedIndex(currentIndex),
        reviewedStepIds = reviewedStepIds.intersect(AndroidTweaksGuidePolicy.steps.mapTo(mutableSetOf()) { it.id })
    )

    fun previous(): AndroidTweaksProgress = copy(currentIndex = (currentIndex - 1).coerceAtLeast(0)).normalized()

    fun next(): AndroidTweaksProgress = copy(currentIndex = currentIndex + 1).normalized()

    fun reviewCurrent(): AndroidTweaksProgress = recordCurrentAndAdvance()

    fun skipCurrent(): AndroidTweaksProgress = recordCurrentAndAdvance()

    fun restart(): AndroidTweaksProgress = AndroidTweaksProgress()

    private fun recordCurrentAndAdvance(): AndroidTweaksProgress {
        val safe = normalized()
        val stepId = AndroidTweaksGuidePolicy.stepAt(safe.currentIndex).id
        return safe.copy(reviewedStepIds = safe.reviewedStepIds + stepId).next()
    }
}
