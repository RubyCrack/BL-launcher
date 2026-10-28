package com.ruben.launcherruby.ui.home.dashboard

import android.app.Application
import android.view.View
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
        } finally {
            presentation.destroy()
            owner.pause().stop().destroy()
        }
    }
}
