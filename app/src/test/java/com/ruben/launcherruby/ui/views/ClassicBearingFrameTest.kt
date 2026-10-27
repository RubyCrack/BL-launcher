package com.ruben.launcherruby.ui.views

import android.app.Application
import com.ruben.launcherruby.ui.common.ViewFrameScheduler
import java.util.function.Consumer
import java.util.function.LongSupplier
import java.util.function.ObjLongConsumer
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class ClassicBearingFrameTest {
    @Test fun unchangedMissingBearingDoesNotRequestAFrame() {
        val view = ClassicSpeedometerView(RuntimeEnvironment.getApplication())
        var frames = 0
        val scheduler = ViewFrameScheduler(null, { true }, LongSupplier { 0L },
            Runnable { frames++ }, ObjLongConsumer { _, _ -> }, Consumer { })
        view.javaClass.getDeclaredField("frameScheduler").apply { isAccessible = true }.set(view, scheduler)

        repeat(10) { view.setBearing(null) }
        assertEquals(0, frames)
        view.setBearing(90f)
        view.setBearing(null)
        assertEquals(2, frames)
        repeat(10) { view.setBearing(null) }
        assertEquals(2, frames)
        view.setBearing(0f)
        assertEquals(3, frames)
    }
}
