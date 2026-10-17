package com.ruben.launcherruby.ui.home.music

internal class HomeMusicBlurResourceOwner(
    private val cancelBackdropWork: () -> Unit,
    private val onVisualEffectsUiHidden: () -> Unit,
    private val onVisualEffectsLowMemory: () -> Unit,
    private val onVisualEffectsDestroy: () -> Unit
) {
    fun onUiHidden() {
        cancelBackdropWork()
        onVisualEffectsUiHidden()
    }

    fun onLowMemory() {
        cancelBackdropWork()
        onVisualEffectsLowMemory()
    }

    fun onDestroy() {
        cancelBackdropWork()
        onVisualEffectsDestroy()
    }
}
