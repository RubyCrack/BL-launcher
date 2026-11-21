package com.ruben.launcherruby.ui.home.dashboard

import android.app.Application
import android.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class GaugeThresholdsTest {

    private val blue = Color.parseColor("#2196F3")
    private val green = Color.parseColor("#4CAF50")
    private val yellow = Color.parseColor("#FFC107")
    private val red = Color.parseColor("#F44336")
    private val neutral = Color.parseColor("#B0FFFFFF")

    @Test
    fun coolantThresholdsFollowC4Dv6RangesAndNaN() {
        assertEquals(neutral, GaugeThresholds.coolant(Float.NaN))
        assertEquals(blue, GaugeThresholds.coolant(69.9f))
        assertEquals(green, GaugeThresholds.coolant(70f))
        assertEquals(green, GaugeThresholds.coolant(100f))
        assertEquals(yellow, GaugeThresholds.coolant(100.1f))
        assertEquals(yellow, GaugeThresholds.coolant(108f))
        assertEquals(red, GaugeThresholds.coolant(108.1f))
    }

    @Test
    fun oilThresholdsFollowC4Dv6RangesAndNaN() {
        assertEquals(neutral, GaugeThresholds.oil(Float.NaN))
        assertEquals(blue, GaugeThresholds.oil(79.9f))
        assertEquals(green, GaugeThresholds.oil(80f))
        assertEquals(green, GaugeThresholds.oil(115f))
        assertEquals(yellow, GaugeThresholds.oil(115.1f))
        assertEquals(yellow, GaugeThresholds.oil(125f))
        assertEquals(red, GaugeThresholds.oil(125.1f))
    }

    @Test
    fun voltageThresholdsAreBidirectionalAndHandleNaN() {
        assertEquals(neutral, GaugeThresholds.voltage(Float.NaN))
        assertEquals(red, GaugeThresholds.voltage(11.9f))
        assertEquals(yellow, GaugeThresholds.voltage(12.0f))
        assertEquals(yellow, GaugeThresholds.voltage(13.2f))
        assertEquals(green, GaugeThresholds.voltage(13.3f))
        assertEquals(green, GaugeThresholds.voltage(14.8f))
        assertEquals(yellow, GaugeThresholds.voltage(14.9f))
        assertEquals(yellow, GaugeThresholds.voltage(15.0f))
        assertEquals(red, GaugeThresholds.voltage(15.1f))
    }

    @Test
    fun boostThresholdsFollowC4Dv6RangesAndNaN() {
        assertEquals(neutral, GaugeThresholds.boost(Float.NaN))
        assertEquals(green, GaugeThresholds.boost(0.0f))
        assertEquals(green, GaugeThresholds.boost(1.3f))
        assertEquals(yellow, GaugeThresholds.boost(1.31f))
        assertEquals(yellow, GaugeThresholds.boost(1.6f))
        assertEquals(red, GaugeThresholds.boost(1.61f))
    }

    @Test
    fun intakeThresholdsHaveNoColdZoneAndHandleNaN() {
        assertEquals(neutral, GaugeThresholds.intake(Float.NaN))
        assertEquals(green, GaugeThresholds.intake(-10f))
        assertEquals(green, GaugeThresholds.intake(44.9f))
        assertEquals(yellow, GaugeThresholds.intake(45f))
        assertEquals(yellow, GaugeThresholds.intake(55f))
        assertEquals(red, GaugeThresholds.intake(55.1f))
    }
}
