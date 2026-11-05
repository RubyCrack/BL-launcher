package com.ruben.launcherruby.features.maps

import android.app.Application
import android.os.Looper
import android.os.SystemClock
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class MapMarkerTickerBudgetTest {
    @Test fun calmClockUsesPublicationBudgetAndCannotRestartAfterRelease() {
        val times = mutableListOf<Long>()
        val animator = factory().create(950L) { times += SystemClock.uptimeMillis() }
        var interval = 50L
        animator.javaClass.getDeclaredField("frameIntervalMs").run {
            isAccessible = true
            set(animator, { interval })
        }
        animator.start()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        assertEquals(3, times.size)
        interval = 200L
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600))
        assertTrue(times.drop(3).zipWithNext().all { (before, after) -> after - before >= 200L })
        animator.release()
        val count = times.size
        animator.start()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertEquals(count, times.size)
    }

    @Test fun defaultClockBoundsActualCallbacksAndCancelsAllPendingFrames() {
        val times = mutableListOf<Long>()
        val animator = factory().create(950L) { times += SystemClock.uptimeMillis() }
        animator.start()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertTrue("Actual callbacks must respect the 33ms thermal ceiling: ${times.size}", times.size <= 31)
        assertTrue(times.zipWithNext().all { (before, after) -> after - before >= 33L })
        animator.cancel()
        val count = times.size
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
        assertEquals(count, times.size)
        animator.release()
    }

    private fun factory(): MapMarkerAnimatorFactory = Class.forName(
        "com.ruben.launcherruby.features.maps.AndroidMapMarkerAnimatorFactory"
    ).getDeclaredField("INSTANCE").run { isAccessible = true; get(null) as MapMarkerAnimatorFactory }
}
