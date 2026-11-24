package com.ruben.launcherruby.ui.views

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class HorizontalFillProgressViewTest {

    @Test fun zeroSizedLayoutAndPaddingCollapseGracefullyWithoutCrashingOnDraw() {
        val view = HorizontalFillProgressView(RuntimeEnvironment.getApplication())
        val canvas = Canvas(Bitmap.createBitmap(64, 16, Bitmap.Config.ARGB_8888))

        view.layout(0, 0, 0, 0)
        view.draw(canvas)

        view.setPadding(20, 4, 20, 4)
        view.layout(0, 0, 30, 12)
        view.draw(canvas)
    }

    @Test fun largeIntMaxAndProgressPreserveExactIntegerPrecisionAndDrawClipped() {
        val view = HorizontalFillProgressView(RuntimeEnvironment.getApplication())
        view.max = 20_000_000
        view.progress = 19_999_999

        assertEquals(20_000_000, view.max)
        assertEquals(19_999_999, view.progress)

        view.layout(0, 0, 200, 24)
        val bitmap = Bitmap.createBitmap(200, 24, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        view.progress = 100_000
        view.draw(Canvas(bitmap))
    }
}
