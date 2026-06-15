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
import androidx.core.graphics.toColorInt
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
            val row = LinearLayout(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
                minimumHeight = dp(68)
                orientation = LinearLayout.VERTICAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                background = ContextCompat.getDrawable(activity, R.drawable.bg_settings_card)
                setPadding(dp(18), dp(12), dp(18), dp(12))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (!JancarAppCatalog.launch(activity, entry)) {
                        AlertUtils.show(activity, "No se pudo abrir \${entry.label}")
                    }
                }
            }
            row.addView(TextView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                typeface = activity.resources.getFont(R.font.montserrat)
                text = entry.label
                setTextColor(Color.WHITE)
                textSize = 16f
            })
            row.addView(TextView(activity).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) }
                typeface = activity.resources.getFont(R.font.montserrat)
                text = entry.packageName
                setTextColor("#99FFFFFF".toColorInt())
                textSize = 13f
            })
            binding.radioSettingsContainer.addView(row)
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
