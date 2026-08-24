package com.ruben.launcherruby.ui.settings

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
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
            onSync = { saveAndSynchronize() }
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

        val size = dp(40)
        val margin = dp(8)
        listOf(
            Color.RED,
            Color.GREEN,
            Color.BLUE,
            Color.YELLOW,
            Color.CYAN,
            Color.MAGENTA,
            Color.WHITE
        ).forEach { color ->
            val view = View(activity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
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
