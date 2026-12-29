package com.ruben.launcherruby.ui.settings

import android.widget.SeekBar

internal class SettingsSliderListener(
    private val preview: (progress: Int, fromUser: Boolean) -> Unit,
    private val save: (progress: Int) -> Unit
) : SeekBar.OnSeekBarChangeListener {
    private var trackingTouch = false

    override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
        // Recover if a drag was aborted (e.g. disabled mid-drag) without onStopTrackingTouch.
        if (trackingTouch && !seekBar.isPressed) trackingTouch = false
        preview(progress, fromUser)
        // Key and accessibility changes never receive onStopTrackingTouch.
        if (fromUser && !trackingTouch) save(progress)
    }

    override fun onStartTrackingTouch(seekBar: SeekBar) {
        trackingTouch = true
    }

    override fun onStopTrackingTouch(seekBar: SeekBar) {
        trackingTouch = false
        save(seekBar.progress)
    }
}
