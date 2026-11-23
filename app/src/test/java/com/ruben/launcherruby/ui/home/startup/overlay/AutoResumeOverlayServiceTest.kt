package com.ruben.launcherruby.ui.home.startup.overlay

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.view.View
import android.view.WindowManager
import com.ruben.launcherruby.ui.home.startup.AutoResumeOverlayReturnController.Event
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AutoResumeOverlayServiceTest {

    @Test fun onDestroyRemovesAddedOverlayUnconditionallyEvenWhenDetached() {
        ShadowSettings.setCanDrawOverlays(true)
        try {
            val events = mutableListOf<Int>()
            val callback = object : ResultReceiver(Handler(Looper.getMainLooper())) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                    events += resultCode
                }
            }
            val intent = Intent(RuntimeEnvironment.getApplication(), AutoResumeOverlayService::class.java)
                .putExtra(AutoResumeOverlayService.EXTRA_CALLBACK, callback)
                .putExtra(AutoResumeOverlayService.EXTRA_DURATION_MS, 10_000L)

            val controller = Robolectric.buildService(AutoResumeOverlayService::class.java, intent).create()
            val service = controller.get()
            val windowManager = mockk<WindowManager>(relaxed = true)
            service.javaClass.getDeclaredField("windowManager").apply { isAccessible = true }.set(service, windowManager)

            controller.startCommand(0, 0)
            val overlayView = service.javaClass.getDeclaredField("overlayView")
                .apply { isAccessible = true }.get(service) as View?
            assertNotNull(overlayView)
            assertFalse(requireNotNull(overlayView).isAttachedToWindow)
            verify(exactly = 1) { windowManager.addView(overlayView, any()) }

            controller.destroy()
            verify(exactly = 1) { windowManager.removeViewImmediate(overlayView) }
            assertTrue(events.contains(Event.UNAVAILABLE.code))
        } finally {
            ShadowSettings.setCanDrawOverlays(false)
        }
    }

    @Test fun closeSystemDialogsOnlyCancelsOnHomeKeyReason() {
        ShadowSettings.setCanDrawOverlays(true)
        try {
            val events = mutableListOf<Int>()
            val callback = object : ResultReceiver(Handler(Looper.getMainLooper())) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                    events += resultCode
                }
            }
            val intent = Intent(RuntimeEnvironment.getApplication(), AutoResumeOverlayService::class.java)
                .putExtra(AutoResumeOverlayService.EXTRA_CALLBACK, callback)
                .putExtra(AutoResumeOverlayService.EXTRA_DURATION_MS, 10_000L)

            val controller = Robolectric.buildService(AutoResumeOverlayService::class.java, intent).create()
            val service = controller.get()
            val windowManager = mockk<WindowManager>(relaxed = true)
            service.javaClass.getDeclaredField("windowManager").apply { isAccessible = true }.set(service, windowManager)
            controller.startCommand(0, 0)

            val app = RuntimeEnvironment.getApplication()
            // Non-home system dialogs (volume, reverse camera, recent apps, missing reason) must be ignored.
            app.sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS).putExtra("reason", "recentapps"))
            app.sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(emptyList<Int>(), events)

            app.sendBroadcast(Intent(Intent.ACTION_CLOSE_SYSTEM_DIALOGS).putExtra("reason", "homekey"))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf(Event.CANCELLED.code), events)

            controller.destroy()
        } finally {
            ShadowSettings.setCanDrawOverlays(false)
        }
    }
}
