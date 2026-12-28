package com.ruben.launcherruby.ui.settings

import com.ruben.launcherruby.ui.common.LauncherDialogBuilder

import android.Manifest
import android.content.pm.PackageManager
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabFeaturesMusicBinding
import com.ruben.launcherruby.ui.common.AlertUtils
import java.lang.ref.WeakReference

internal class SettingsMusicWaveController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val updateButtonState: (TextView?, Boolean) -> Unit
) {
    private var activeDialog: AlertDialog? = null
    private var waveBinding: WeakReference<TabFeaturesMusicBinding>? = null

    fun bind(binding: TabFeaturesMusicBinding) {
        waveBinding = WeakReference(binding)
        configureWave(binding)
    }

    fun onRecordAudioPermissionGranted() {
        profilePrefs.putString(Prefs.Key.WAVE_MODE, WAVE_REACTIVE)
        updateWaveSelection(WAVE_REACTIVE)
        AlertUtils.show(activity, "Reactive ON")
    }

    fun dismissDialogs() {
        try {
            activeDialog?.dismiss()
        } finally {
            activeDialog = null
            waveBinding?.clear()
            waveBinding = null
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
            activity.requestPermissions(
                arrayOf(Manifest.permission.RECORD_AUDIO),
                SettingsMusicController.REQ_RECORD_AUDIO
            )
        }
    }

    private fun updateWaveSelection(mode: String) {
        val binding = waveBinding?.get() ?: return
        if (!binding.root.isAttachedToWindow) return
        updateButtonState(binding.btnWaveOff, mode == WAVE_OFF)
        updateButtonState(binding.btnWaveSimulated, mode == WAVE_SIMULATED)
        updateButtonState(binding.btnWaveReactive, mode == WAVE_REACTIVE)
    }

    private fun showReactivePopup(onAccept: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed) return
        val view = activity.layoutInflater.inflate(R.layout.dialog_warning, null)
        val dialog = LauncherDialogBuilder(activity)
            .setView(view)
            .setCancelable(true)
            .create()

        view.findViewById<TextView>(R.id.txtTitle).text = "Modo Reactivo"
        view.findViewById<TextView>(R.id.txtMessage).text =
            "Android exige permiso de audio para analizar la salida de la radio. No se graba sonido. " +
                "Algunas radios FM pueden no exponer su audio."
        view.findViewById<android.widget.Button>(R.id.btnCancel).visibility = View.GONE
        view.findViewById<android.widget.Button>(R.id.btnAccept).text = "ENTENDIDO"
        view.findViewById<android.widget.Button>(R.id.btnAccept).setOnClickListener {
            onAccept()
            dialog.dismiss()
        }
        activeDialog?.dismiss()
        dialog.setOnDismissListener { if (activeDialog === dialog) activeDialog = null }
        activeDialog = dialog

        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.show()
    }

    private companion object {
        const val WAVE_OFF = "off"
        const val WAVE_SIMULATED = "simulated"
        const val WAVE_REACTIVE = "reactive"
    }
}
