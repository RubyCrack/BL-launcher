package com.ruben.launcherruby.ui.home.dashboard

import android.app.Application
import android.view.View
import com.ruben.launcherruby.core.events.LauncherEventBus
import com.ruben.launcherruby.core.thermal.ThermalLevel
import com.ruben.launcherruby.databinding.ActivityHomePerformanceBinding
import com.ruben.launcherruby.testing.MapSettingsTestActivity
import com.ruben.launcherruby.ui.home.HomeViews
import com.ruben.launcherruby.ui.home.telemetry.TripComputer
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HomePerformanceDashboardLifecycleTest {
    @Test fun bindingWhileHotAndLaterWarmUpdateReachEveryInstrument() {
        val previous = LauncherEventBus.health.value
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().visible()
        val activity = owner.get()
        val binding = ActivityHomePerformanceBinding.inflate(activity.layoutInflater)
        val presentation = HomePerformanceDashboardController(binding, HomeViews(), TripComputer())
        val instruments = listOf(binding.tachoViewPerformance, binding.gaugeTurbo, binding.gaugeCoolant,
            binding.gaugeLoad, binding.gaugeIntake, binding.gaugeVoltage, binding.gaugeOil,
            binding.gaugeThrottle, binding.gaugeMap)
        fun interval(view: View): Any? {
            val scheduler = view.javaClass.getDeclaredField("frameScheduler").apply { isAccessible = true }.get(view)
            return scheduler.javaClass.getDeclaredField("intervalMs").apply { isAccessible = true }.get(scheduler)
        }
        try {
            LauncherEventBus.updateThermal(ThermalLevel.HOT, 90)
            presentation.bindShell()
            instruments.forEach { assertNull(interval(it)) }
            presentation.setThermalLevel(ThermalLevel.WARM)
            instruments.forEach { assertEquals(50L, interval(it)) }
            presentation.pause()
            presentation.setThermalLevel(ThermalLevel.NORMAL)
            instruments.forEach {
                assertEquals(33L, interval(it))
                assertFalse(it.javaClass.getDeclaredField("motionActive").apply { isAccessible = true }.getBoolean(it))
            }
        } finally {
            presentation.destroy()
            LauncherEventBus.updateThermal(previous.thermalLevel, previous.thermalTempC)
            owner.pause().stop().destroy()
        }
    }

    @Test fun pauseResumeAndDestroyControlTachoMotionWhileWindowRemainsVisible() {
        val owner = Robolectric.buildActivity(MapSettingsTestActivity::class.java).setup().visible()
        val activity = owner.get()
        val binding = ActivityHomePerformanceBinding.inflate(activity.layoutInflater)
        val presentation = HomePerformanceDashboardController(binding, HomeViews(), TripComputer())
        activity.setContentView(binding.root)
        binding.root.measure(View.MeasureSpec.makeMeasureSpec(1024, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY))
        binding.root.layout(0, 0, 1024, 600)
        assertTrue(binding.tachoViewPerformance.isAttachedToWindow)
        assertTrue(binding.tachoViewPerformance.isShown)
        val motion = binding.tachoViewPerformance.javaClass.getDeclaredField("motionActive").apply { isAccessible = true }
        try {
            presentation.bindShell()
            presentation.start()
            presentation.resume()
            assertTrue(motion.getBoolean(binding.tachoViewPerformance))
            presentation.pause()
            assertFalse("Performance pause must revoke motion instead of relying only on window invisibility",
                motion.getBoolean(binding.tachoViewPerformance))
            assertTrue(binding.tachoViewPerformance.isShown)
            presentation.resume()
            assertTrue(motion.getBoolean(binding.tachoViewPerformance))
            presentation.destroy()
            assertFalse(motion.getBoolean(binding.tachoViewPerformance))
            presentation.applyVisualEffects(neon = false, metal = false)
            assertFalse(binding.tachoViewPerformance.isNeonGlowEnabled)
            assertFalse(binding.gaugeTurbo.isMetalGlowEnabled)
            presentation.applyVisualEffects(neon = true, metal = true)
            assertTrue(binding.tachoViewPerformance.isNeonGlowEnabled)
            assertTrue(binding.gaugeTurbo.isMetalGlowEnabled)
        } finally {
            presentation.destroy()
            owner.pause().stop().destroy()
        }
    }
}
