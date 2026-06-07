package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.core.prefs.*
import com.ruben.launcherruby.core.events.*
import com.ruben.launcherruby.core.common.*
import com.ruben.launcherruby.hardware.canbus.*
import com.ruben.launcherruby.hardware.apps.*
import com.ruben.launcherruby.features.music.*
import com.ruben.launcherruby.features.maps.*
import com.ruben.launcherruby.features.weather.*
import com.ruben.launcherruby.features.theme.*
import com.ruben.launcherruby.ui.views.*
import android.Manifest
import android.content.pm.PackageManager
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.TabFeaturesMusicBinding
import com.ruben.launcherruby.core.common.AlertUtils
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager

class SettingsMusicController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val updateButtonState: (TextView?, Boolean) -> Unit
) {

    fun bind(binding: TabFeaturesMusicBinding) {
        configureToggle(binding.btnResumeOff, binding.btnResumeOn, Prefs.Key.AUTO_RESUME, false)
        configureToggle(binding.btnMusicWidgetOff, binding.btnMusicWidgetOn, Prefs.Key.SHOW_MUSIC_WIDGET, true)
        configureDynamicAlbumBackground(binding)
        configureVinylEffect(binding)
        configureWave(binding)
        configureMusicProgressStyle(binding)
    }

    fun onRecordAudioPermissionGranted() {
        profilePrefs.putString(Prefs.Key.WAVE_MODE, WAVE_REACTIVE)
        updateWaveSelection(WAVE_REACTIVE)
        AlertUtils.show(activity, "Reactive ON")
    }

    private fun configureToggle(buttonOff: TextView, buttonOn: TextView, key: String, defaultValue: Boolean) {
        fun update(on: Boolean, persist: Boolean) {
            if (persist) profilePrefs.putBoolean(key, on)
            updateButtonState(buttonOff, !on)
            updateButtonState(buttonOn, on)
        }
        update(profilePrefs.getBoolean(key, defaultValue), false)
        buttonOff.setOnClickListener { update(false, true) }
        buttonOn.setOnClickListener { update(true, true) }
    }

    private fun configureDynamicAlbumBackground(binding: TabFeaturesMusicBinding) {
        val buttonOff = binding.btnAlbumBackgroundOff
        val buttonOn = binding.btnAlbumBackgroundOn

        fun update(on: Boolean) {
            updateButtonState(buttonOff, !on)
            updateButtonState(buttonOn, on)
        }

        update(profilePrefs.getBoolean(Prefs.Key.DYNAMIC_ALBUM_BACKGROUND, Prefs.Default.DYNAMIC_ALBUM_BACKGROUND))
        buttonOff.setOnClickListener {
            profilePrefs.putBoolean(Prefs.Key.DYNAMIC_ALBUM_BACKGROUND, false)
            update(false)
        }
        buttonOn.setOnClickListener {
            if (profilePrefs.getBoolean(Prefs.Key.DYNAMIC_ALBUM_BACKGROUND, Prefs.Default.DYNAMIC_ALBUM_BACKGROUND)) {
                return@setOnClickListener
            }
            showDynamicAlbumPopup(
                onAccept = {
                    profilePrefs.putBoolean(Prefs.Key.DYNAMIC_ALBUM_BACKGROUND, true)
                    update(true)
                },
                onCancel = { update(false) }
            )
        }
    }

    private fun configureVinylEffect(binding: TabFeaturesMusicBinding) {
        val buttonOff = binding.btnVinylOff
        val buttonOn = binding.btnVinylOn

        fun update(on: Boolean) {
            updateButtonState(buttonOff, !on)
            updateButtonState(buttonOn, on)
        }

        update(profilePrefs.getBoolean(Prefs.Key.VINYL_EFFECT, Prefs.Default.VINYL_EFFECT))
        
        buttonOff.setOnClickListener {
            profilePrefs.putBoolean(Prefs.Key.VINYL_EFFECT, false)
            update(false)
        }
        
        buttonOn.setOnClickListener {
            profilePrefs.putBoolean(Prefs.Key.VINYL_EFFECT, true)
            update(true)
        }
    }

    private fun configureMusicProgressStyle(binding: TabFeaturesMusicBinding) {
        fun update(style: String) {
            updateButtonState(binding.btnProgressLine, style == PROGRESS_LINE)
            updateButtonState(binding.btnProgressBlock, style == PROGRESS_BLOCK)
            updateButtonState(binding.btnProgressRing, style == PROGRESS_RING)
        }

        update(profilePrefs.getString(Prefs.Key.MUSIC_PROGRESS_STYLE, Prefs.Default.MUSIC_PROGRESS_STYLE))

        binding.btnProgressLine.setOnClickListener {
            profilePrefs.putString(Prefs.Key.MUSIC_PROGRESS_STYLE, PROGRESS_LINE)
            update(PROGRESS_LINE)
        }
        binding.btnProgressBlock.setOnClickListener {
            profilePrefs.putString(Prefs.Key.MUSIC_PROGRESS_STYLE, PROGRESS_BLOCK)
            update(PROGRESS_BLOCK)
        }
        binding.btnProgressRing.setOnClickListener {
            profilePrefs.putString(Prefs.Key.MUSIC_PROGRESS_STYLE, PROGRESS_RING)
            update(PROGRESS_RING)
        }
    }

    private fun configureWave(binding: TabFeaturesMusicBinding) {
        fun update(mode: String) {
            updateButtonState(binding.btnWaveOff, mode == WAVE_OFF)
            updateButtonState(binding.btnWaveSimulated, mode == WAVE_SIMULATED)
            updateButtonState(binding.btnWaveReactive, mode == WAVE_REACTIVE)
        }

        binding.btnWaveOff.setOnClickListener {
            profilePrefs.putString(Prefs.Key.WAVE_MODE, WAVE_OFF)
            update(WAVE_OFF)
        }
        binding.btnWaveSimulated.setOnClickListener {
            profilePrefs.putString(Prefs.Key.WAVE_MODE, WAVE_SIMULATED)
            update(WAVE_SIMULATED)
        }
        binding.btnWaveReactive.setOnClickListener {
            if (profilePrefs.getString(Prefs.Key.WAVE_MODE, Prefs.Default.WAVE_MODE) != WAVE_REACTIVE) {
                showReactivePopup { activateReactive() }
            }
        }
        update(profilePrefs.getString(Prefs.Key.WAVE_MODE, Prefs.Default.WAVE_MODE))
    }

    private fun activateReactive() {
        if (ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            profilePrefs.putString(Prefs.Key.WAVE_MODE, WAVE_REACTIVE)
            updateWaveSelection(WAVE_REACTIVE)
            AlertUtils.show(activity, "Reactive OK")
        } else {
            activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_RECORD_AUDIO)
        }
    }

    private fun updateWaveSelection(mode: String) {
        updateButtonState(activity.findViewById(R.id.btnWaveOff), mode == WAVE_OFF)
        updateButtonState(activity.findViewById(R.id.btnWaveSimulated), mode == WAVE_SIMULATED)
        updateButtonState(activity.findViewById(R.id.btnWaveReactive), mode == WAVE_REACTIVE)
    }

    private fun showDynamicAlbumPopup(onAccept: () -> Unit, onCancel: () -> Unit) {
        AlertDialog.Builder(activity)
            .setTitle("Dynamic album background")
            .setMessage(
                "Album artwork colors will animate the music background.\n\n" +
                    "This can slightly increase CPU/GPU usage, cause frequent color changes, " +
                    "and reduce readability with some artwork.\n\n" +
                    "Wave, progress and LED accents will remain dynamic even if this option is disabled."
            )
            .setPositiveButton("ACTIVATE") { _, _ -> onAccept() }
            .setNegativeButton("CANCEL") { _, _ -> onCancel() }
            .setOnCancelListener { onCancel() }
            .show()
    }

    private fun showReactivePopup(onAccept: () -> Unit) {
        AlertDialog.Builder(activity)
            .setTitle("Modo Reactivo")
            .setMessage("Mic access required.")
            .setPositiveButton("OK") { _, _ -> onAccept() }
            .show()
    }

    companion object {
        const val REQ_RECORD_AUDIO = 1001
        private const val PROGRESS_LINE = "line"
        private const val PROGRESS_BLOCK = "block"
        private const val PROGRESS_RING = "ring"
        private const val WAVE_OFF = "off"
        private const val WAVE_SIMULATED = "simulated"
        private const val WAVE_REACTIVE = "reactive"
    }
}
