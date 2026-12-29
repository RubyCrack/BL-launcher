package com.ruben.launcherruby.ui.settings

import android.app.Application
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.accessibility.AccessibilityNodeInfo
import android.graphics.Color
import android.widget.SeekBar
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.databinding.TabDisplayBrightnessBinding
import com.ruben.launcherruby.databinding.TabDisplayGpsBinding
import com.ruben.launcherruby.databinding.TabDisplayLedBinding
import com.ruben.launcherruby.databinding.TabDisplayNocheBinding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class SettingsSliderRegressionTest {
    private val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.Theme_LauncherRuby)
    private val prefs = ProfilePrefsManager(context)

    @Test
    fun brightnessKeyChangeSurvivesRebindingWithoutPersistingProgrammaticChanges() {
        val binding = TabDisplayBrightnessBinding.inflate(LayoutInflater.from(context))
        var brightness = 0f
        val controller = SettingsBrightnessController(prefs, { _, _ -> }) { brightness = it }
        controller.bind(binding)
        assertEquals(-1, prefs.getInt(Prefs.Key.BRILLO_VALOR, -1))
        val key = KeyEvent.KEYCODE_DPAD_RIGHT
        binding.seekBrillo.keyProgressIncrement = 1
        assertTrue(binding.seekBrillo.onKeyDown(key, KeyEvent(KeyEvent.ACTION_DOWN, key)))
        assertEquals(71, prefs.getInt(Prefs.Key.BRILLO_VALOR, -1))
        assertEquals(.71f, brightness, .001f)

        binding.seekBrillo.progress = 10
        controller.bind(binding)
        assertEquals(61, binding.seekBrillo.progress)
        assertEquals("71%", binding.txtBrilloValor.text.toString())
    }

    @Test
    fun bothNightHoursPersistAccessibilityChangesWithoutTouch() {
        val binding = TabDisplayNocheBinding.inflate(LayoutInflater.from(context))
        val controller = SettingsNightModeController(prefs) { _, _ -> }
        controller.bind(binding)
        assertEquals(-1, prefs.getInt(Prefs.Key.NOCHE_HORA_INI, -1))
        assertEquals(-1, prefs.getInt(Prefs.Key.NOCHE_HORA_FIN, -1))
        for ((slider, hour) in listOf(binding.seekNocheInicio to 22, binding.seekNocheFin to 8)) {
            val args = Bundle().apply {
                putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, hour.toFloat())
            }
            assertTrue(slider.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, args))
            slider.progress = 0
        }
        controller.bind(binding)
        assertEquals(22, binding.seekNocheInicio.progress)
        assertEquals(8, binding.seekNocheFin.progress)
    }

    @Test
    fun touchDragOnlySavesOnceOnReleaseThenAcceptsKeyInputAgain() {
        val slider = SeekBar(context)
        val writes = mutableListOf<Int>()
        val listener = SettingsSliderListener(preview = { _, _ -> }, save = { writes += it })
        slider.isPressed = true
        listener.onStartTrackingTouch(slider)
        for (value in 10..20) {
            slider.progress = value
            listener.onProgressChanged(slider, value, true)
        }
        assertTrue(writes.isEmpty())
        slider.isPressed = false
        listener.onStopTrackingTouch(slider)
        listener.onProgressChanged(slider, 21, true)
        assertEquals(listOf(20, 21), writes)
    }

    @Test
    fun abortedTouchDragSelfHealsForSubsequentKeyInput() {
        val slider = SeekBar(context)
        val writes = mutableListOf<Int>()
        val listener = SettingsSliderListener(preview = { _, _ -> }, save = { writes += it })
        slider.isPressed = true
        listener.onStartTrackingTouch(slider)
        slider.progress = 12
        listener.onProgressChanged(slider, 12, true)
        assertTrue(writes.isEmpty())

        // Drag aborted without onStopTrackingTouch (e.g. disabled mid-drag).
        slider.isPressed = false
        slider.progress = 13
        listener.onProgressChanged(slider, 13, true)
        assertEquals(listOf(13), writes)
    }

    @Test
    fun ledAndGpsSlidersPersistAccessibilityChangesWithoutTouch() {
        val fixture = Robolectric.buildActivity(AppCompatActivity::class.java).create()
        try {
            val activity = fixture.get()
            activity.setTheme(R.style.Theme_LauncherRuby)
            val activityPrefs = ProfilePrefsManager(activity)

            val ledBinding = TabDisplayLedBinding.inflate(LayoutInflater.from(activity))
            SettingsLedController(activity, activityPrefs) { _, _ -> }.bind(ledBinding)
            val redArgs = Bundle().apply {
                putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 10f)
            }
            assertTrue(
                ledBinding.seekLedR.performAccessibilityAction(
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                    redArgs
                )
            )
            assertEquals(10, Color.red(activityPrefs.getInt(Prefs.Key.LED_STATIC_COLOR, -1)))

            val gpsBinding = TabDisplayGpsBinding.inflate(LayoutInflater.from(activity))
            SettingsGpsController(activity, activityPrefs) { _, _ -> }.bind(gpsBinding)
            val gpsArgs = Bundle().apply {
                putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 4f)
            }
            assertTrue(
                gpsBinding.seekGpsIntervalo.performAccessibilityAction(
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id,
                    gpsArgs
                )
            )
            assertEquals(5_000L, activityPrefs.getLong(Prefs.Key.GPS_INTERVALO_MS, -1L))
        } finally {
            fixture.destroy()
        }
    }
}
