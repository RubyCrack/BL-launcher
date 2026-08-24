package com.ruben.launcherruby.ui.settings

import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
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

    fun bind(binding: TabFeaturesMusicBinding) {
        backgroundController.bind(binding)
        presentationController.bind(binding)
        waveController.bind(binding)
    }

    fun dismissDialogs() {
        backgroundController.dismissDialogs()
        waveController.dismissDialogs()
    }

    fun onRecordAudioPermissionGranted() {
        waveController.onRecordAudioPermissionGranted()
    }

    companion object {
        const val REQ_RECORD_AUDIO = 1001
    }
}
