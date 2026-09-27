package com.ruben.launcherruby.ui.settings

import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabFunctionsMusicPlaybackBinding
import com.ruben.launcherruby.databinding.TabFeaturesMusicBinding

class SettingsMusicController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val updateButtonState: (TextView?, Boolean) -> Unit,
    private val mostrarInfo: (titulo: String, mensaje: String) -> Unit
) {
    private val backgroundController = SettingsMusicBackgroundController(
        activity,
        profilePrefs,
        updateButtonState
    )
    private val presentationController = SettingsMusicPresentationController(
        activity,
        profilePrefs,
        updateButtonState,
        mostrarInfo
    )
    private val waveController = SettingsMusicWaveController(
        activity,
        profilePrefs,
        updateButtonState
    )

    fun bindVisual(binding: TabFeaturesMusicBinding) {
        backgroundController.bind(binding)
        presentationController.bindVisual(binding)
        waveController.bind(binding)
    }

    fun onShowVisual(binding: TabFeaturesMusicBinding) {
        backgroundController.refreshCanvasPresentation(binding)
    }

    fun bindPlayback(binding: TabFunctionsMusicPlaybackBinding) {
        presentationController.bindPlayback(binding)
    }

    fun onShowPlayback(binding: TabFunctionsMusicPlaybackBinding) = Unit

    fun dismissDialogs() {
        var firstFailure: RuntimeException? = null
        try {
            backgroundController.dismissDialogs()
        } catch (failure: RuntimeException) {
            firstFailure = failure
        }
        try {
            waveController.dismissDialogs()
        } catch (failure: RuntimeException) {
            if (firstFailure == null) firstFailure = failure
        }
        firstFailure?.let { throw it }
    }

    fun onRecordAudioPermissionGranted() {
        waveController.onRecordAudioPermissionGranted()
    }

    companion object {
        const val REQ_RECORD_AUDIO = 1001
    }
}
