package com.ruben.launcherruby.ui.home.startup

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.ruben.launcherruby.ui.home.startup.overlay.AutoResumeOverlayService
import com.ruben.launcherruby.R
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(AndroidJUnit4::class)
class AutoResumeOverlayServiceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val events = CopyOnWriteArrayList<Int>()
    private var originalFlags = 0

    @Before fun allowOverlay() {
        instrumentation.uiAutomation.executeShellCommand("appops set ${context.packageName} SYSTEM_ALERT_WINDOW allow")
            .use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
        val info = instrumentation.uiAutomation.serviceInfo
        originalFlags = info.flags
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        instrumentation.uiAutomation.serviceInfo = info
    }
    @After fun cleanup() {
        context.stopService(Intent(context, AutoResumeOverlayService::class.java))
        instrumentation.waitForIdleSync()
        val info = instrumentation.uiAutomation.serviceInfo
        info.flags = originalFlags
        instrumentation.uiAutomation.serviceInfo = info
    }

    @Test fun automaticReturnStillWaitsFiveSecondsAndSendsOneTerminalEvent() {
        val start = SystemClock.elapsedRealtime()
        startOverlay()
        await { events.isNotEmpty() }
        assertTrue(SystemClock.elapsedRealtime() - start >= 4_900L)
        assertEquals(listOf(AutoResumeOverlayReturnController.Event.RETURN.code), events.toList())
        context.stopService(Intent(context, AutoResumeOverlayService::class.java))
        instrumentation.waitForIdleSync()
        assertEquals(1, events.size)
    }

    @Test fun stayReallyStopsTimerAndSecondTapReturns() {
        startOverlay()
        clickOverlay()
        await { events.isNotEmpty() }
        assertEquals(listOf(AutoResumeOverlayReturnController.Event.MANUAL.code), events.toList())
        SystemClock.sleep(5_200L)
        assertEquals(1, events.size)
        clickOverlay()
        await { events.size == 2 }
        assertEquals(listOf(AutoResumeOverlayReturnController.Event.MANUAL.code, AutoResumeOverlayReturnController.Event.RETURN.code), events.toList())
    }

    @Test fun stoppingServiceWhileWaitingReleasesOwnershipOnce() {
        startOverlay()
        await { overlayNode() != null }
        context.stopService(Intent(context, AutoResumeOverlayService::class.java))
        await { events.isNotEmpty() }
        assertEquals(listOf(AutoResumeOverlayReturnController.Event.UNAVAILABLE.code), events.toList())
    }

    @Test fun thirtySecondStartupCountdownIsVisibleAndCancelable() = checkStartupCountdown(30_000L)
    @Test fun oneMinuteStartupCountdownIsVisibleAndCancelable() = checkStartupCountdown(60_000L)
    @Test fun invalidDurationFallsBackToFiveSeconds() = checkStartupCountdown(-1L, 5L)

    private fun checkStartupCountdown(durationMs: Long, expectedSeconds: Long = durationMs / 1000L) {
        startOverlay(durationMs)
        await {
            instrumentation.uiAutomation.windows.asSequence().mapNotNull { it.root }
                .flatMap { it.findAccessibilityNodeInfosByViewId("${context.packageName}:id/tvCountdown").asSequence() }
                .any { it.text?.toString() == context.getString(R.string.auto_resume_seconds, expectedSeconds) }
        }
        clickOverlay()
        await { events.isNotEmpty() }
        assertEquals(listOf(AutoResumeOverlayReturnController.Event.MANUAL.code), events.toList())
    }

    private fun startOverlay(durationMs: Long = 5_000L) {
        val callback = object : ResultReceiver(Handler(Looper.getMainLooper())) {
            override fun onReceiveResult(resultCode: Int, resultData: android.os.Bundle?) { events += resultCode }
        }
        context.startService(Intent(context, AutoResumeOverlayService::class.java)
            .putExtra(AutoResumeOverlayService.EXTRA_CALLBACK, callback)
            .putExtra(AutoResumeOverlayService.EXTRA_DURATION_MS, durationMs))
    }
    private fun overlayNode(): AccessibilityNodeInfo? = instrumentation.uiAutomation.windows.asSequence()
        .mapNotNull { it.root }.flatMap { it.findAccessibilityNodeInfosByViewId("${context.packageName}:id/contentContainer").asSequence() }
        .firstOrNull()
    private fun clickOverlay() {
        await { overlayNode() != null }
        assertTrue(overlayNode()!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }
    private fun await(condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + 10_000L
        while (SystemClock.elapsedRealtime() < end) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        assertTrue("Timed out waiting for overlay", condition())
    }
}
