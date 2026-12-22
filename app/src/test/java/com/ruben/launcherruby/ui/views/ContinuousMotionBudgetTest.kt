package com.ruben.launcherruby.ui.views

import android.animation.ValueAnimator
import android.app.Activity
import android.view.View
import android.widget.FrameLayout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowVisualizer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class ContinuousMotionBudgetTest {
    @Test fun silenceSkipsBarCalculationAndDisabledMotionStopsCapture() {
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val scale = ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
        io.mockk.mockkStatic(android.media.audiofx.Visualizer::class)
        io.mockk.every { android.media.audiofx.Visualizer.getCaptureSizeRange() } returns intArrayOf(128, 1024)
        io.mockk.every { android.media.audiofx.Visualizer.getMaxCaptureRate() } returns 20_000
        try {
            val wave = RadioWaveView(host.get())
            host.get().setContentView(wave)
            host.visible()
            showWindow(wave)
            wave.layout(0, 0, 320, 120)
            wave.iniciarConVisualizer(0)
            val visualizer = field(wave, "visualizer") as android.media.audiofx.Visualizer
            val shadow = org.robolectric.Shadows.shadowOf(visualizer)
            shadow.triggerDataCapture()
            shadow.triggerDataCapture()
            assertEquals(2, (field(wave, "fftFrameCount") as java.util.concurrent.atomic.AtomicInteger).get())
            assertNull(field(wave, "fftAmps"))

            shadow.setSource(object : ShadowVisualizer.VisualizerSource {
                override fun getFft(fft: ByteArray): Int {
                    fft.fill(64)
                    return android.media.audiofx.Visualizer.SUCCESS
                }
            })
            shadow.triggerDataCapture()
            assertNotNull(field(wave, "fftAmps"))
            val count = (field(wave, "fftFrameCount") as java.util.concurrent.atomic.AtomicInteger).get()
            scale.invoke(null, 0f)
            shadow.triggerDataCapture()
            shadow.triggerDataCapture()
            assertEquals(count, (field(wave, "fftFrameCount") as java.util.concurrent.atomic.AtomicInteger).get())
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertNull(field(wave, "visualizer"))
            assertNull(field(wave, "fftAmps"))
        } finally {
            host.pause().stop().destroy()
            scale.invoke(null, 1f)
            io.mockk.unmockkStatic(android.media.audiofx.Visualizer::class)
        }
    }

    @Test fun pausedEqualizerNeverSchedulesMotionAndVisibilityKeepsItStopped() {
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        try {
            val view = MiniEqualizerView(host.get())
            host.get().setContentView(view)
            host.visible()
            showWindow(view)
            assertTrue("attached=${view.isAttachedToWindow} shown=${view.isShown} window=${view.windowVisibility}", view.isAttachedToWindow && view.isShown && view.windowVisibility == View.VISIBLE)
            view.setAnimationBudget(33L)
            view.setPlaying(false)
            assertFalse(canAnimate(view))
            view.setPlaying(true)
            assertTrue(canAnimate(view))
            view.visibility = View.GONE
            assertFalse(canAnimate(view))
            assertFalse(field(view, "frameScheduled") as Boolean)
        } finally { host.pause().stop().destroy() }
    }

    @Test fun disabledSystemMotionKeepsAllContinuousViewsStatic() {
        val scale = ValueAnimator::class.java.getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)
        scale.invoke(null, 0f)
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        try {
            val parent = FrameLayout(host.get())
            val gradient = AnimatedGradientView(host.get())
            val wave = RadioWaveView(host.get())
            val equalizer = MiniEqualizerView(host.get())
            listOf(gradient, wave, equalizer).forEach { parent.addView(it) }
            host.get().setContentView(parent)
            host.visible()
            showWindow(gradient)
            gradient.reanudarAnimador()
            wave.iniciar()
            equalizer.setAnimationBudget(33L)
            equalizer.setPlaying(true)
            assertFalse(field(gradient, "animadorActivo") as Boolean)
            assertFalse(wave.javaClass.getDeclaredMethod("isRenderingVisible").run {
                isAccessible = true; invoke(wave) as Boolean
            })
            assertFalse(canAnimate(equalizer))
        } finally { host.pause().stop().destroy(); scale.invoke(null, 1f) }
    }

    private fun showWindow(view: View) {
        val attachment = View::class.java.getDeclaredField("mAttachInfo").run { isAccessible = true; get(view) }
        attachment.javaClass.getDeclaredField("mWindowVisibility").run {
            isAccessible = true; setInt(attachment, View.VISIBLE)
        }
    }

    private fun canAnimate(view: MiniEqualizerView) = view.javaClass.getDeclaredMethod("canAnimate")
        .run { isAccessible = true; invoke(view) as Boolean }
    private fun field(owner: Any, name: String) = owner.javaClass.getDeclaredField(name)
        .run { isAccessible = true; get(owner) }
}
