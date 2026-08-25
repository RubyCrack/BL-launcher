package com.ruben.launcherruby.ui.home.map

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class HomeMapFusionControllerTickerTest {

    @Test
    fun `ticker stops rescheduling when fusion is disabled at runtime`() {
        var enabled = true
        val scheduler = RecordingFusionTickerScheduler()
        val controller = HomeMapFusionController(
            isFusionEnabled = { enabled },
            vehicleSpeedSample = { null },
            applyRealLocation = {},
            applyPredictedLocation = {},
            ticker = scheduler
        )

        controller.start()
        assertNotNull(scheduler.pending)
        assertEquals(1, scheduler.postCount)

        enabled = false
        scheduler.runPending()

        assertNull(scheduler.pending)
        assertEquals(1, scheduler.postCount)
    }

    private class RecordingFusionTickerScheduler : FusionTickerScheduler {
        var pending: Runnable? = null
        var postCount = 0

        override fun postDelayed(task: Runnable, delayMs: Long) {
            pending = task
            postCount++
        }

        override fun removeCallbacks(task: Runnable) {
            if (pending === task) pending = null
        }

        fun runPending() {
            val task = pending
            pending = null
            task?.run()
        }
    }
}
