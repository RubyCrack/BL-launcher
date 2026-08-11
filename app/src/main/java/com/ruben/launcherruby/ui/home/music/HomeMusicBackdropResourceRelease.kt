package com.ruben.launcherruby.ui.home.music

internal class HomeMusicBackdropResourceRelease(
    private val cancelBackdropWork: () -> Unit,
    private val cancelAuraWork: () -> Unit,
    private val cancelPaletteWork: () -> Unit,
    private val releaseBlurResources: () -> Unit
) {
    fun run() {
        cancelBackdropWork()
        cancelAuraWork()
        cancelPaletteWork()
        releaseBlurResources()
    }
}
