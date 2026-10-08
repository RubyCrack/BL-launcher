package com.ruben.launcherruby.ui.views

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AngularTachoNeonTest {
    @Test fun disablingNeonRemovesTipHaloWithoutRemovingRpmFill() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val view = AngularTachoView(instrumentation.targetContext)
            view.setMotionActive(false)
            view.measure(View.MeasureSpec.makeMeasureSpec(500, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY))
            view.layout(0, 0, 500, 240)
            view.setRpm(3500)
            // Isolate the tip halo: the peak marker has a separate neon path.
            view.javaClass.getDeclaredField("rpmPeak").apply { isAccessible = true }.setFloat(view, 0f)
            val on = Bitmap.createBitmap(500, 240, Bitmap.Config.ARGB_8888)
            val off = Bitmap.createBitmap(500, 240, Bitmap.Config.ARGB_8888)
            try {
                view.isNeonGlowEnabled = true; view.draw(Canvas(on))
                view.isNeonGlowEnabled = false; view.draw(Canvas(off))
                val onPixels = IntArray(500 * 240); val offPixels = IntArray(onPixels.size)
                on.getPixels(onPixels, 0, 500, 0, 0, 500, 240)
                off.getPixels(offPixels, 0, 500, 0, 0, 500, 240)
                assertFalse("Neon OFF must remove the tip halo even without a peak marker", onPixels.contentEquals(offPixels))
                val fill = view.javaClass.getDeclaredField("pathFill").apply { isAccessible = true }.get(view) as android.graphics.Path
                assertFalse("The RPM fill remains present", fill.isEmpty)
                assertTrue(offPixels.any { (it ushr 24) > 0 })
            } finally { on.recycle(); off.recycle() }
        }
    }
}
