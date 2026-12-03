package com.ruben.launcherruby.ui.home.dashboard

import android.view.View
import android.widget.LinearLayout
import androidx.constraintlayout.widget.ConstraintLayout
import com.ruben.launcherruby.R
import com.ruben.launcherruby.databinding.ActivityHomeBinding

/** Owns only the layout changes made when entering Minimal; view state stays with its controllers. */
internal class ClassicMinimalLayout(private val binding: ActivityHomeBinding) {
    private val surface = binding.classicMainSurface
    private val ids = listOf(
        R.id.classicVerticalSplit, R.id.classicBottomConnectionsSplit, R.id.classicBottomWeatherSplit, R.id.classicTopBottom,
        R.id.classicVolumeBottom, R.id.classicSpeedCard, R.id.classicMusicCard,
        R.id.classicVolumeCard, R.id.classicWeatherCard, R.id.classicSafeRouteCard,
        R.id.classicConnectivityCard
    )
    private val original = ids.associateWith { id ->
        ConstraintLayout.LayoutParams(surface.findViewById<View>(id).layoutParams as ConstraintLayout.LayoutParams)
    }
    private val vehicleSplit = ConstraintLayout.LayoutParams(binding.classicVehicleSplit.layoutParams as ConstraintLayout.LayoutParams)
    private val fapSplit = ConstraintLayout.LayoutParams(binding.classicFapSplit.layoutParams as ConstraintLayout.LayoutParams)
    private val vehicleReadings = ConstraintLayout.LayoutParams(binding.classicVehicleReadings.layoutParams as ConstraintLayout.LayoutParams)
    private val connectivityContent = binding.classicVehicleSplit.parent as View
    private val connectivityPaddingTop = connectivityContent.paddingTop
    private val connectivityPaddingBottom = connectivityContent.paddingBottom
    private val weatherRow = binding.imgWeatherIcon.parent as View
    private val weatherRowHeight = weatherRow.layoutParams.height
    private val weatherIconWidth = binding.imgWeatherIcon.layoutParams.width
    private val weatherIconHeight = binding.imgWeatherIcon.layoutParams.height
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

    fun apply(enabled: Boolean, showObd: Boolean = true, speedVisible: Boolean = true) {
        if (!enabled) {
            setVerticalVolume(false)
            original.forEach { (id, params) ->
                surface.findViewById<View>(id).layoutParams = ConstraintLayout.LayoutParams(params)
            }
            binding.classicVehicleSplit.layoutParams = ConstraintLayout.LayoutParams(vehicleSplit)
            binding.classicFapSplit.layoutParams = ConstraintLayout.LayoutParams(fapSplit)
            binding.classicVehicleReadings.layoutParams = ConstraintLayout.LayoutParams(vehicleReadings)
            binding.classicFapReading.visibility = View.GONE
            binding.classicQuickStatus.visibility = View.GONE
            binding.classicQuickStatusDivider.visibility = View.GONE
            connectivityContent.setPaddingRelative(connectivityContent.paddingStart, connectivityPaddingTop, connectivityContent.paddingEnd, connectivityPaddingBottom)
            volumeContent.setPaddingRelative(volumePaddingStart, volumePaddingTop, volumePaddingEnd, volumePaddingBottom)
            applyWeatherLayout(false)
            applyClockLayout(false)
            applySpeedVisibility(minimal = false, speedVisible = speedVisible)
            volume.txtMediaVolume.visibility = volumeLabelVisibility
            listOf(volume.btnVolumeDown to (volumeDownSize to volumeDownPadding), volume.btnVolumeUp to (volumeUpSize to volumeUpPadding)).forEach { (button, saved) ->
                val (size, pad) = saved
                button.layoutParams = button.layoutParams.apply { width = size.first; height = size.second }
                button.setPaddingRelative(pad[0], pad[1], pad[2], pad[3])
            }
            return
        }
        fun change(id: Int, block: ConstraintLayout.LayoutParams.() -> Unit) {
            val view = surface.findViewById<View>(id)
            val params = ConstraintLayout.LayoutParams(view.layoutParams as ConstraintLayout.LayoutParams)
            params.block()
            view.layoutParams = params
        }
        fun ConstraintLayout.LayoutParams.place(start: Int, end: Int, top: Int, bottom: Int) {
            startToStart = start; startToEnd = UNSET
            endToEnd = end; endToStart = UNSET
            topToTop = top; topToBottom = UNSET
            bottomToBottom = bottom; bottomToTop = UNSET
            setMargins(0, 0, 0, 0)
            marginStart = 0; marginEnd = 0
        }
        val halfGap = dp(6)
        val headerGap = dp(8)
        change(R.id.classicVerticalSplit) { guidePercent = .36f }
        change(R.id.classicBottomWeatherSplit) { guidePercent = if (showObd) .68f else .89f }
        change(R.id.classicBottomConnectionsSplit) { orientation = ConstraintLayout.LayoutParams.HORIZONTAL; guidePercent = .40f }
        change(R.id.classicTopBottom) { guidePercent = .31f }
        change(R.id.classicVolumeBottom) { guidePercent = .70f }
        val parent = ConstraintLayout.LayoutParams.PARENT_ID
        val rightEdge = if (showObd) parent else R.id.classicBottomWeatherSplit
        change(R.id.classicSpeedCard) {
            place(parent, R.id.classicVerticalSplit, parent, R.id.classicBottomConnectionsSplit)
            topToTop = UNSET; topToBottom = R.id.txtClockMap
            topMargin = headerGap; rightMargin = halfGap; marginEnd = halfGap; bottomMargin = halfGap
        }
        change(R.id.classicWeatherCard) {
            place(parent, R.id.classicVerticalSplit, R.id.classicBottomConnectionsSplit, R.id.classicVolumeBottom)
            topMargin = halfGap; rightMargin = halfGap; marginEnd = halfGap; bottomMargin = halfGap
        }
        change(R.id.classicSafeRouteCard) {
            place(R.id.classicVerticalSplit, rightEdge, parent, R.id.classicTopBottom)
            topToTop = UNSET; topToBottom = R.id.txtClockMap
            topMargin = headerGap; leftMargin = halfGap; marginStart = halfGap; bottomMargin = halfGap
            if (!showObd) { rightMargin = halfGap; marginEnd = halfGap }
        }
        change(R.id.classicConnectivityCard) {
            place(R.id.classicVerticalSplit, rightEdge, R.id.classicTopBottom, R.id.classicVolumeBottom)
            topMargin = halfGap; leftMargin = halfGap; marginStart = halfGap; bottomMargin = halfGap
            if (!showObd) { rightMargin = halfGap; marginEnd = halfGap }
        }
        if (showObd) {
            change(R.id.classicMusicCard) {
                place(parent, R.id.classicBottomWeatherSplit, R.id.classicVolumeBottom, parent)
                topMargin = halfGap; rightMargin = halfGap; marginEnd = halfGap
            }
            change(R.id.classicVolumeCard) {
                place(R.id.classicBottomWeatherSplit, parent, R.id.classicVolumeBottom, parent)
                topMargin = halfGap; leftMargin = halfGap; marginStart = halfGap
            }
            binding.classicVehicleSplit.layoutParams = ConstraintLayout.LayoutParams(vehicleSplit).apply { guidePercent = .25f }
            binding.classicFapSplit.layoutParams = ConstraintLayout.LayoutParams(fapSplit).apply { guidePercent = .52f }
            binding.classicVehicleReadings.layoutParams = ConstraintLayout.LayoutParams(vehicleReadings).apply {
                endToEnd = UNSET; endToStart = R.id.classicFapSplit
            }
            volumeContent.setPaddingRelative(dp(6), volumePaddingTop, dp(6), volumePaddingBottom)
        } else {
            change(R.id.classicMusicCard) {
                place(parent, parent, R.id.classicVolumeBottom, parent)
                topMargin = halfGap
            }
            change(R.id.classicVolumeCard) {
                place(R.id.classicBottomWeatherSplit, parent, parent, R.id.classicVolumeBottom)
                topToTop = UNSET; topToBottom = R.id.txtClockMap
                topMargin = headerGap; leftMargin = halfGap; marginStart = halfGap; bottomMargin = halfGap
            }
            binding.classicVehicleSplit.layoutParams = ConstraintLayout.LayoutParams(vehicleSplit).apply { guidePercent = .44f }
            binding.classicFapSplit.layoutParams = ConstraintLayout.LayoutParams(fapSplit)
            binding.classicVehicleReadings.layoutParams = ConstraintLayout.LayoutParams(vehicleReadings)
            volumeContent.setPaddingRelative(dp(6), dp(8), dp(6), dp(8))
        }
        binding.classicFapReading.visibility = if (showObd) View.VISIBLE else View.GONE
        binding.classicQuickStatus.visibility = if (showObd) View.VISIBLE else View.GONE
        binding.classicQuickStatusDivider.visibility = if (showObd) View.VISIBLE else View.GONE
        setVerticalVolume(!showObd)
        connectivityContent.setPaddingRelative(connectivityContent.paddingStart, dp(4), connectivityContent.paddingEnd, dp(4))
        applyWeatherLayout(true)
        applyClockLayout(true)
        applySpeedVisibility(minimal = true, speedVisible = speedVisible)
        volume.txtMediaVolume.visibility = View.GONE
        listOf(volume.btnVolumeDown, volume.btnVolumeUp).forEach { button ->
            button.layoutParams = button.layoutParams.apply { width = dp(48); height = dp(48) }
            val pad = dp(8)
            button.setPadding(pad, pad, pad, pad)
        }
    }

    fun applySpeedVisibility(minimal: Boolean, speedVisible: Boolean) {
        binding.classicSpeedCard.visibility = if (speedVisible) View.VISIBLE else View.INVISIBLE
        binding.classicSpeedometer.visibility = if (minimal) View.GONE else View.VISIBLE
        binding.minimalSpeedGroup.visibility = if (minimal) View.VISIBLE else View.GONE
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
        binding.classicWeatherContent.orientation = if (enabled) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        binding.classicWeatherOutside.layoutParams = (binding.classicWeatherOutside.layoutParams as LinearLayout.LayoutParams).apply {
            width = if (enabled) 0 else LinearLayout.LayoutParams.MATCH_PARENT
            weight = if (enabled) 1f else 0f
        }
        binding.classicWeatherHvac.visibility = if (enabled) View.VISIBLE else View.GONE
        weatherRow.layoutParams = weatherRow.layoutParams.apply { height = if (enabled) dp(46) else weatherRowHeight }
        binding.imgWeatherIcon.layoutParams = binding.imgWeatherIcon.layoutParams.apply {
            width = if (enabled) dp(36) else weatherIconWidth
            height = if (enabled) dp(36) else weatherIconHeight
        }
    }

    private fun dp(value: Int) = (value * surface.resources.displayMetrics.density + .5f).toInt()

    private companion object {
        const val UNSET = ConstraintLayout.LayoutParams.UNSET
    }
}
