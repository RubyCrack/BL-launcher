package com.ruben.launcherruby.ui.home.music

internal class HomeMusicBlurResourceOwner(
    private val cancelBackdropWork: () -> Unit,
    private val onVisualEffectsUiHidden: () -> Unit,
    private val onVisualEffectsLowMemory: () -> Unit,
    private val onVisualEffectsDestroy: () -> Unit,
    private val requestBlurRelease: () -> Unit
) {
    @Suppress("UNUSED_PARAMETER")
    constructor(
        cancelBackdropWork: () -> Unit,
        cancelAuraWork: () -> Unit,
        cancelPaletteWork: () -> Unit,
        requestBlurRelease: () -> Unit
    ) : this(
        cancelBackdropWork = cancelBackdropWork,
        onVisualEffectsUiHidden = { cancelAuraWork(); cancelPaletteWork() },
        onVisualEffectsLowMemory = { cancelAuraWork(); cancelPaletteWork() },
        onVisualEffectsDestroy = { cancelAuraWork(); cancelPaletteWork() },
        requestBlurRelease = requestBlurRelease
    )

    fun onUiHidden() {
        cancelBackdropWork()
        onVisualEffectsUiHidden()
        requestBlurRelease()
    }

    fun onLowMemory() {
        cancelBackdropWork()
        onVisualEffectsLowMemory()
        requestBlurRelease()
    }

    fun onDestroy() {
        cancelBackdropWork()
        onVisualEffectsDestroy()
        requestBlurRelease()
    }
}
