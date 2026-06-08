package com.ruben.launcherruby.ui.settings

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.common.AlertUtils
import com.ruben.launcherruby.databinding.TabGeneralAboutBinding
import com.ruben.launcherruby.databinding.TabGeneralExitBinding
import com.ruben.launcherruby.databinding.TabGeneralRadioBinding
import com.ruben.launcherruby.databinding.TabGeneralUpdateBinding
import com.ruben.launcherruby.hardware.apps.JancarAppCatalog

class SettingsGeneralController(
    private val activity: AppCompatActivity,
    private val ejecutarReboot: () -> Unit,
    private val restablecerConfig: () -> Unit,
    private val finishAffinity: () -> Unit,
    private val versionName: String
) {

    fun bindRadio(binding: TabGeneralRadioBinding) {
        val entries = JancarAppCatalog.availableRadioSettings(activity)
        fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()
        binding.txtNoRadioSettings.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE

        binding.radioSettingsContainer.removeAllViews()
        entries.forEach { entry ->
            val button = TextView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(54)
                ).apply { bottomMargin = dp(10) }
                background = ContextCompat.getDrawable(activity, R.drawable.perfil_borde)
                typeface = activity.resources.getFont(R.font.montserrat)
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp(20), 0, dp(20), 0)
                text = entry.label
                setTextColor(Color.WHITE)
                textSize = 15f
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (!JancarAppCatalog.launch(activity, entry)) {
                        AlertUtils.show(activity, "No se pudo abrir \${entry.label}")
                    }
                }
            }
            binding.radioSettingsContainer.addView(button)
        }
    }

    fun bindAbout(binding: TabGeneralAboutBinding) {
        binding.rowDeviceNameValue.text = Build.MODEL
        binding.rowAndroidValue.text    = "Android \${Build.VERSION.RELEASE}"
        binding.rowSoftwareValue.text   = versionName
    }

    fun bindUpdate(binding: TabGeneralUpdateBinding) {
        binding.txtVersionInstalada.text = "V: \$versionName"
        binding.btnCheckUpdate.setOnClickListener {
            try {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/RubyCrack/BL-launcher/releases")))
            } catch (e: Exception) {
                android.util.Log.e("Settings", "Update fail: \${e.message}")
            }
        }
    }

    fun bindExit(binding: TabGeneralExitBinding) {
        binding.btnAndroidSettings.setOnClickListener {
            activity.startActivity(android.content.Intent(android.provider.Settings.ACTION_SETTINGS))
        }
        binding.btnExit.setOnClickListener   { finishAffinity() }
        binding.btnReboot.setOnClickListener { ejecutarReboot() }
        binding.btnReset.setOnClickListener  { restablecerConfig() }
    }
}
