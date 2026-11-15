package com.ruben.launcherruby.ui.common

import android.app.Application
import android.os.Looper
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.ruben.launcherruby.R
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class InAppAlertManagerStartupContractTest {

    @Test
    fun startupAlertQueuesWithoutToastAndDeliversUponResume() {
        ShadowToast.reset()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(6_000L))
        val fixture = Robolectric.buildActivity(AppCompatActivity::class.java).create().start()
        val activity = fixture.get()
        activity.setTheme(R.style.Theme_LauncherRuby)
        try {
            InAppAlertManager.showStartup("Alerta diferida de arranque")
            assertNull(ShadowToast.getTextOfLatestToast())
            assertNull(activity.findViewById<TextView>(R.id.txtInAppAlertMessage))

            InAppAlertManager.onActivityResumed(activity)
            val textView = activity.findViewById<TextView>(R.id.txtInAppAlertMessage)
            assertEquals("Alerta diferida de arranque", textView?.text?.toString())
        } finally {
            InAppAlertManager.onActivityDestroyed(activity)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(6_000L))
            fixture.stop().destroy()
        }
    }

    @Test
    fun pendingStartupAlertExpiresBeforeDelayedResume() {
        ShadowToast.reset()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(6_000L))
        val fixture = Robolectric.buildActivity(AppCompatActivity::class.java).create().start()
        val activity = fixture.get()
        activity.setTheme(R.style.Theme_LauncherRuby)
        try {
            InAppAlertManager.showStartup("Alerta caducada")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(5_001L))

            InAppAlertManager.onActivityResumed(activity)
            assertNull(activity.findViewById<TextView>(R.id.txtInAppAlertMessage))
            assertNull(ShadowToast.getTextOfLatestToast())
        } finally {
            InAppAlertManager.onActivityDestroyed(activity)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(6_000L))
            fixture.stop().destroy()
        }
    }
}
