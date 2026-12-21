package com.ruben.launcherruby.ui.home.dashboard

import android.view.View
import android.widget.LinearLayout
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.constraintlayout.widget.ConstraintSet
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityHomeBinding
import com.ruben.launcherruby.databinding.LayoutClassicFapBinding
import com.ruben.launcherruby.databinding.LayoutClassicQuickStatusBinding

/** Owns only the layout changes made when entering Minimal; view state stays with its controllers. */
internal class ClassicMinimalLayout(private val binding: ActivityHomeBinding) {
    private val surface = binding.classicMainSurface
    private val minimal = ConstraintSet().apply { load(surface.context, R.xml.classic_minimal_constraints) }
    private val noObd by lazy {
        ConstraintSet().apply { load(surface.context, R.xml.classic_minimal_no_obd_constraints) }
    }
    private val noObdIds by lazy { noObd.knownIds.toSet() }
    private val original = minimal.knownIds.filter { it > 0 }.associate { id ->
        val view = surface.findViewById<View>(id)
        view to ConstraintLayout.LayoutParams(view.layoutParams as ConstraintLayout.LayoutParams)
    }
    private val connectivityContent = binding.classicVehicleSplit.parent as View
    private val connectivityPaddingTop = connectivityContent.paddingTop
    private val connectivityPaddingBottom = connectivityContent.paddingBottom
    private val weather = binding.classicWeatherCard
    private val weatherRow = weather.imgWeatherIcon.parent as View
    private val weatherRowHeight = weatherRow.layoutParams.height
    private val weatherIconWidth = weather.imgWeatherIcon.layoutParams.width
    private val weatherIconHeight = weather.imgWeatherIcon.layoutParams.height
    private val volume = binding.classicVolumeCard
    private val volumeContent = volume.classicVolumeContent
    private val volumeChildren = (0 until volumeContent.childCount).map { volumeContent.getChildAt(it) }
    private val volumePaddingStart = volumeContent.paddingStart
    private val volumePaddingTop = volumeContent.paddingTop
    private val volumePaddingEnd = volumeContent.paddingEnd
    private val volumePaddingBottom = volumeContent.paddingBottom
    private val volumeLabelVisibility = volume.txtMediaVolume.visibility
    private val volumeDownSize = volume.btnVolumeDown.layoutParams.width to volume.btnVolumeDown.layoutParams.height
    private val volumeUpSize = volume.btnVolumeUp.layoutParams.width to volume.btnVolumeUp.layoutParams.height
    private val volumeDownPadding = intArrayOf(
        volume.btnVolumeDown.paddingStart, volume.btnVolumeDown.paddingTop,
        volume.btnVolumeDown.paddingEnd, volume.btnVolumeDown.paddingBottom
    )
    private val volumeUpPadding = intArrayOf(
        volume.btnVolumeUp.paddingStart, volume.btnVolumeUp.paddingTop,
        volume.btnVolumeUp.paddingEnd, volume.btnVolumeUp.paddingBottom
    )
    private val clockHeight = binding.txtClockMap.layoutParams.height
    private val clockTextSizePx = binding.txtClockMap.textSize
    private var verticalVolume = false
    var fap: LayoutClassicFapBinding? = null
        private set
    var quickStatus: LayoutClassicQuickStatusBinding? = null
        private set

    fun apply(enabled: Boolean, showObd: Boolean = true, speedVisible: Boolean = true) {
        for ((view, normalParams) in original) {
            val params = ConstraintLayout.LayoutParams(normalParams)
            if (enabled) {
                val constraints = if (!showObd && view.id in noObdIds) noObd else minimal
                constraints.applyToLayoutParams(view.id, params)
            }
            view.layoutParams = params
        }
        val showObdPanels = enabled && showObd
        if (showObdPanels && fap == null) {
            fap = LayoutClassicFapBinding.bind(binding.classicFapStub.inflate())
            quickStatus = LayoutClassicQuickStatusBinding.bind(binding.classicQuickStatusStub.inflate())
            binding.root.setTag(R.id.tag_home_surface_style, null)
        }
        val obdVisibility = if (showObdPanels) View.VISIBLE else View.GONE
        fap?.root?.visibility = obdVisibility
        quickStatus?.root?.visibility = obdVisibility
        binding.classicQuickStatusDivider.visibility = obdVisibility
        if (!enabled) {
            setVerticalVolume(false)
            connectivityContent.setPaddingRelative(connectivityContent.paddingStart, connectivityPaddingTop, connectivityContent.paddingEnd, connectivityPaddingBottom)
            volumeContent.setPaddingRelative(volumePaddingStart, volumePaddingTop, volumePaddingEnd, volumePaddingBottom)
            applyWeatherLayout(false)
            applyClockLayout(false)
            applySpeedVisibility(minimal = false, speedVisible = speedVisible, showObd = false)
            volume.txtMediaVolume.visibility = volumeLabelVisibility
            listOf(volume.btnVolumeDown to (volumeDownSize to volumeDownPadding), volume.btnVolumeUp to (volumeUpSize to volumeUpPadding)).forEach { (button, saved) ->
                val (size, pad) = saved
                button.layoutParams = button.layoutParams.apply { width = size.first; height = size.second }
                button.setPaddingRelative(pad[0], pad[1], pad[2], pad[3])
            }
            return
        }
        volumeContent.setPaddingRelative(dp(6), if (showObd) volumePaddingTop else dp(8),
            dp(6), if (showObd) volumePaddingBottom else dp(8))
        setVerticalVolume(!showObd)
        val connectivityPadV = if (showObd) 0 else dp(4)
        connectivityContent.setPaddingRelative(connectivityContent.paddingStart, connectivityPadV, connectivityContent.paddingEnd, connectivityPadV)
        applyWeatherLayout(true)
        applyClockLayout(true)
        applySpeedVisibility(minimal = true, speedVisible = speedVisible, showObd = showObd)
        volume.txtMediaVolume.visibility = View.GONE
        listOf(volume.btnVolumeDown, volume.btnVolumeUp).forEach { button ->
            button.layoutParams = button.layoutParams.apply { width = dp(48); height = dp(48) }
            val pad = dp(8)
            button.setPadding(pad, pad, pad, pad)
        }
    }

    fun applySpeedVisibility(minimal: Boolean, speedVisible: Boolean, showObd: Boolean = false) {
        val showObdTacho = minimal && showObd
        binding.classicSpeedCard.visibility = if (speedVisible || showObdTacho) View.VISIBLE else View.INVISIBLE
        binding.classicSpeedometer.visibility = if (minimal) View.GONE else View.VISIBLE
        binding.classicObdTachoGroup.visibility = if (showObdTacho) View.VISIBLE else View.GONE
        binding.txtClassicObdSpeed.visibility = if (showObdTacho && speedVisible) View.VISIBLE else View.GONE
        binding.minimalSpeedGroup.visibility = if (minimal && !showObd) View.VISIBLE else View.GONE
        binding.txtClassicSpeed.visibility = if (minimal) View.GONE else View.VISIBLE
        binding.txtKmh.visibility = if (speedVisible && !minimal) View.VISIBLE else View.GONE
        binding.classicSpeedThemeBackground.visibility = if (minimal) View.GONE else View.VISIBLE
    }

    private fun applyClockLayout(minimal: Boolean) {
        val clock = binding.txtClockMap
        if (minimal) {
            clock.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 26f)
        } else {
            clock.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, clockTextSizePx)
        }
        clock.layoutParams = clock.layoutParams.apply {
            height = if (minimal) dp(42) else clockHeight
        }
    }

    private fun setVerticalVolume(vertical: Boolean) {
        if (verticalVolume == vertical) return
        verticalVolume = vertical
        volumeContent.orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        volumeContent.removeAllViews()
        if (vertical) {
            // Keep all 5 XML children attached (GONE for horizontal-only views) so tree walks never drop nodes.
            val verticalOrder = listOf(
                volume.btnVolumeUp,
                volume.classicVolumeVerticalSeek,
                volume.btnVolumeDown,
                volume.txtMediaVolume,
                volume.classicVolumeSeek
            )
            verticalOrder.forEach(volumeContent::addView)
            volume.classicVolumeSeek.visibility = View.GONE
            volume.classicVolumeVerticalSeek.visibility = View.VISIBLE
        } else {
            volumeChildren.forEach(volumeContent::addView)
            volume.classicVolumeVerticalSeek.visibility = View.GONE
            volume.classicVolumeSeek.visibility = View.VISIBLE
        }
    }

    private fun applyWeatherLayout(enabled: Boolean) {
        weather.classicWeatherContent.orientation = if (enabled) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        weather.classicWeatherOutside.layoutParams = (weather.classicWeatherOutside.layoutParams as LinearLayout.LayoutParams).apply {
            width = if (enabled) 0 else LinearLayout.LayoutParams.MATCH_PARENT
            weight = if (enabled) 1f else 0f
        }
        weather.classicWeatherHvac.visibility = if (enabled) View.VISIBLE else View.GONE
        weatherRow.layoutParams = weatherRow.layoutParams.apply { height = if (enabled) dp(46) else weatherRowHeight }
        weather.imgWeatherIcon.layoutParams = weather.imgWeatherIcon.layoutParams.apply {
            width = if (enabled) dp(36) else weatherIconWidth
            height = if (enabled) dp(36) else weatherIconHeight
        }
    }

    private fun dp(value: Int) = (value * surface.resources.displayMetrics.density + .5f).toInt()

}
