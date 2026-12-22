package com.ruben.launcherruby.ui.views

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Looper
import android.widget.FrameLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AnimatedGradientViewTest {
    @Test fun inactiveConfigurationKeepsShaderAndAppliesLatestShapeOnResume() {
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        try {
            val parent = FrameLayout(host.get())
            val view = AnimatedGradientView(host.get()).apply { pausarAnimador() }
            parent.addView(view, FrameLayout.LayoutParams(100, 80))
            host.get().setContentView(parent)
            host.visible()
            view.layout(0, 0, 100, 80)
            val canvas = RecordingCanvas()
            val initial = canvas.shader(view)
            assertTrue(initial is LinearGradient)
            view.setMusicPanelPresentation(true)
            view.configureCanvas(enabled = true, intensity = "high")
            view.setStaticPresentation(true)
            view.setStaticPresentation(false)
            assertSame(initial, canvas.shader(view))
            view.reanudarAnimador()
            val animated = canvas.shader(view)
            assertTrue(animated is LinearGradient)
            assertNotSame(initial, animated)
            view.configureCanvas(enabled = true, intensity = "HIGH")
            assertSame(animated, canvas.shader(view))
            view.setMusicPanelPresentation(false)
            val radial = canvas.shader(view)
            assertTrue(radial is RadialGradient)
            view.pausarAnimador()
            assertSame(initial, canvas.shader(view))
            view.reanudarAnimador()
            assertSame(radial, canvas.shader(view))
            view.pausarAnimador()
            assertSame(initial, canvas.shader(view))
            parent.removeView(view)
            parent.addView(view, FrameLayout.LayoutParams(100, 80))
            assertTrue(canvas.shader(view) is LinearGradient)
        } finally { host.pause().stop().destroy() }
    }

    @Test fun effectivePaletteAndSizeChangesRebuildOnlyWhenNeeded() {
        val view = AnimatedGradientView(RuntimeEnvironment.getApplication()).apply {
            pausarAnimador()
            layout(0, 0, 100, 80)
            setMaxColorChannel(0)
        }
        val canvas = RecordingCanvas()
        val black = canvas.shader(view)
        view.setColores(Color.RED, Color.BLUE)
        assertSame(black, canvas.shader(view))
        view.setMaxColorChannel(255)
        assertNotSame(black, canvas.shader(view))
        assertTrue(Color.red(canvas.pixel(0, 0)) > Color.blue(canvas.pixel(0, 0)))
        val restored = canvas.shader(view)
        view.layout(0, 0, 120, 80)
        assertNotSame(restored, canvas.shader(view))
    }

    @Test fun visiblePauseInvalidatesOnceAndStopsPeriodicWork() {
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        try {
            val parent = FrameLayout(host.get())
            val view = AnimatedGradientView(host.get())
            parent.addView(view, FrameLayout.LayoutParams(100, 80))
            host.get().setContentView(parent)
            host.visible()
            view.layout(0, 0, 100, 80)
            view.reanudarAnimador()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(250))
            val shadow = shadowOf(view)
            shadow.clearWasInvalidated()
            view.pausarAnimador()
            assertTrue(shadow.wasInvalidated())
            shadow.clearWasInvalidated()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
            assertFalse(shadow.wasInvalidated())
        } finally { host.pause().stop().destroy() }
    }

    private class RecordingCanvas(private val bitmap: Bitmap = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888)) : Canvas(bitmap) {
        fun pixel(x: Int, y: Int): Int = bitmap.getPixel(x, y)
        private var recorded: Shader? = null
        override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
            recorded = paint.shader
            super.drawRect(left, top, right, bottom, paint)
        }
        fun shader(view: AnimatedGradientView): Shader? {
            recorded = null
            view.draw(this)
            return recorded
        }
    }
}
