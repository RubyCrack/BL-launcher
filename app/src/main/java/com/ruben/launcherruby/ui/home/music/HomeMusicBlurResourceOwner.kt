package com.ruben.launcherruby.ui.home.music

internal class HomeMusicBlurResourceOwner(
    private val cancelBackdropWork: () -> Unit,
    private val cancelAuraWork: () -> Unit,
    private val cancelPaletteWork: () -> Unit,
    private val requestBlurRelease: () -> Unit
) {
    fun onUiHidden() {
        cancelProducers()
        requestBlurRelease()
    }

    fun onLowMemory() {
        cancelProducers()
        requestBlurRelease()
    }

    fun onDestroy() {
        cancelProducers()
        requestBlurRelease()
    }

    private fun cancelProducers() {
        cancelBackdropWork()
        cancelAuraWork()
        cancelPaletteWork()
    }
}
