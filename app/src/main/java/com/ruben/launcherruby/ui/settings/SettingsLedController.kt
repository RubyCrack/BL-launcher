package com.ruben.launcherruby.ui.settings

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.theme.ThemeManager
import com.ruben.launcherruby.databinding.TabDisplayLedBinding

internal class SettingsLedController(
    private val activity: AppCompatActivity,
    private val profilePrefs: ProfilePrefsManager,
    private val updateButtonState: (TextView?, Boolean) -> Unit
) {
    fun bind(binding: TabDisplayLedBinding) {
        configureMode(binding)
        configureColorControls(binding)
    }

    private fun configureMode(binding: TabDisplayLedBinding) {
        fun selectMode(mode: String, persist: Boolean) {
            if (persist) profilePrefs.putString(Prefs.Key.LED_MODE, mode)
            val dynamic = SettingsDisplayModePolicy.isDynamicLedMode(mode)
            updateButtonState(binding.btnLedDynamic, dynamic)
            updateButtonState(binding.btnLedStatic, !dynamic)
            binding.layoutLedStaticControls.visibility = if (dynamic) View.GONE else View.VISIBLE
            binding.txtLedModeDesc.setText(if (dynamic) R.string.settings_led_dynamic_description
                else R.string.settings_led_static_description)
        }

        selectMode(profilePrefs.getString(Prefs.Key.LED_MODE, "dynamic"), false)
        binding.btnLedDynamic.setOnClickListener { selectMode("dynamic", true) }
        binding.btnLedStatic.setOnClickListener { selectMode("static", true) }
    }

    private fun configureColorControls(binding: TabDisplayLedBinding) {
        fun updatePreview() {
            val color = Color.rgb(
                binding.seekLedR.progress,
                binding.seekLedG.progress,
                binding.seekLedB.progress
            )
            binding.txtLedR.text = Color.red(color).toString()
            binding.txtLedG.text = Color.green(color).toString()
            binding.txtLedB.text = Color.blue(color).toString()
            (binding.viewLedColorPreview.background as? GradientDrawable)?.setColor(color)
            binding.txtLedColorHex.text = "#%02X%02X%02X".format(
                Color.red(color),
                Color.green(color),
                Color.blue(color)
            )
        }

        fun saveAndSynchronize() {
            val color = Color.rgb(
                binding.seekLedR.progress,
                binding.seekLedG.progress,
                binding.seekLedB.progress
            )
            profilePrefs.putInt(Prefs.Key.LED_STATIC_COLOR, color)
            ThemeManager.updatePhysicalButtonsColor(activity, color)
        }

        val listener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) updatePreview()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                saveAndSynchronize()
            }
        }
        listOf(binding.seekLedR, binding.seekLedG, binding.seekLedB).forEach {
            it.setOnSeekBarChangeListener(listener)
        }

        val storedColor = profilePrefs.getInt(Prefs.Key.LED_STATIC_COLOR, Color.RED)
        binding.seekLedR.progress = Color.red(storedColor)
        binding.seekLedG.progress = Color.green(storedColor)
        binding.seekLedB.progress = Color.blue(storedColor)
        updatePreview()

        configurePresets(
            binding.layoutLedPresets,
            binding.seekLedR,
            binding.seekLedG,
            binding.seekLedB,
            onSync = {
                updatePreview()
                saveAndSynchronize()
            }
        )
    }

    private fun configurePresets(
        layout: LinearLayout,
        red: SeekBar,
        green: SeekBar,
        blue: SeekBar,
        onSync: () -> Unit
    ) {
        val density = activity.resources.displayMetrics.density
        fun dp(value: Int): Int = (value * density + 0.5f).toInt()

        layout.removeAllViews()
        val size = dp(48)
        val margin = dp(4)
        listOf(
            Color.RED to R.string.settings_led_red,
            Color.GREEN to R.string.settings_led_green,
            Color.BLUE to R.string.settings_led_blue,
            Color.YELLOW to R.string.settings_led_yellow,
            Color.CYAN to R.string.settings_led_cyan,
            Color.MAGENTA to R.string.settings_led_magenta,
            Color.WHITE to R.string.settings_led_white
        ).forEach { (color, label) ->
            val view = View(activity).apply {
                contentDescription = activity.getString(label)
                isFocusable = true
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                    setStroke(dp(1), Color.GRAY)
                }
                layoutParams = LinearLayout.LayoutParams(size, size).apply {
                    setMargins(margin, margin, margin, margin)
                }
                setOnClickListener {
                    red.progress = Color.red(color)
                    green.progress = Color.green(color)
                    blue.progress = Color.blue(color)
                    onSync()
                }
            }
            layout.addView(view)
        }
    }
}
