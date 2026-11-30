package com.ruben.launcherruby.ui.views

import android.animation.ValueAnimator
import android.app.Activity
import android.os.Looper
import android.provider.Settings
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class RadioWaveAnimationRecoveryTest {
    @Test
    fun attachedWaveNotifiesOwnerOnAnimatorScaleChangesAndUnregistersOnDetach() {
        val scale = durationScaleSetter()
        scale.invoke(null, 1f)
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val wave = RadioWaveView(host.get())
        val changes = mutableListOf<Boolean>()
        try {
            wave.setAnimatorScaleChangeListener { changes += it }
            host.get().setContentView(wave)
            host.visible()
            assertTrue(field(wave, "animatorScaleObserverRegistered") as Boolean)

            scale.invoke(null, 0f)
            notifyScaleChange(wave)
            scale.invoke(null, 1f)
            notifyScaleChange(wave)
            assertEquals(listOf(false, true), changes)

            host.get().setContentView(View(host.get()))
            assertFalse(field(wave, "animatorScaleObserverRegistered") as Boolean)
            scale.invoke(null, 0f)
            notifyScaleChange(wave)
            assertEquals(listOf(false, true), changes)

            host.get().setContentView(wave)
            assertTrue(field(wave, "animatorScaleObserverRegistered") as Boolean)
            wave.setAnimatorScaleChangeListener(null)
            assertFalse(field(wave, "animatorScaleObserverRegistered") as Boolean)
            scale.invoke(null, 1f)
            notifyScaleChange(wave)
            assertEquals(listOf(false, true), changes)
        } finally {
            host.pause().stop().destroy()
            scale.invoke(null, 1f)
        }
    }

    @Test
    fun viewDoesNotStartItselfWhenScaleReturnsAfterDisabledStartup() {
        val scale = durationScaleSetter()
        scale.invoke(null, 0f)
        val host = Robolectric.buildActivity(Activity::class.java).setup().visible()
        val wave = RadioWaveView(host.get())
        try {
            wave.setAnimatorScaleChangeListener { }
            host.get().setContentView(wave)
            host.visible()
            wave.iniciar()
            assertEquals("STOPPED", field(wave, "mode").toString())

            scale.invoke(null, 1f)
            notifyScaleChange(wave)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("STOPPED", field(wave, "mode").toString())
        } finally {
            host.pause().stop().destroy()
            scale.invoke(null, 1f)
        }
    }

    private fun notifyScaleChange(view: View) {
        view.context.contentResolver.notifyChange(
            Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE),
            null
        )
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun durationScaleSetter() = ValueAnimator::class.java
        .getDeclaredMethod("setDurationScale", Float::class.javaPrimitiveType)

    private fun field(owner: Any, name: String) = owner.javaClass.getDeclaredField(name)
        .run {
            isAccessible = true
            get(owner)
        }
}
