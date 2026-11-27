package com.ruben.launcherruby.ui.home.map

import com.ruben.launcherruby.features.maps.location.FusionState
import com.ruben.launcherruby.features.maps.location.LocationFusionAdapter
import com.ruben.launcherruby.features.maps.location.LocationFusionEngine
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
        setMotorFix(controller)

        controller.start()
        assertNotNull(scheduler.pending)
        assertEquals(1_200L, scheduler.lastDelayMs)
        assertEquals(1, scheduler.postCount)

        enabled = false
        scheduler.runPending()

        assertNull(scheduler.pending)
        assertEquals(1, scheduler.postCount)
    }

    @Test
    fun `repeated starts leave exactly one queued tick`() {
        val scheduler = RecordingFusionTickerScheduler()
        val controller = HomeMapFusionController(
            isFusionEnabled = { true },
            vehicleSpeedSample = { null },
            applyRealLocation = {},
            applyPredictedLocation = {},
            ticker = scheduler
        )
        setMotorFix(controller)

        repeat(3) { controller.start() }

        assertEquals(1, scheduler.pendingCount)
        controller.stop()
        assertNull(scheduler.pending)
    }

    @Test
    fun `repeated stops remove pending tick and cannot reschedule it`() {
        val scheduler = RecordingFusionTickerScheduler()
        val controller = HomeMapFusionController(
            isFusionEnabled = { true },
            vehicleSpeedSample = { null },
            applyRealLocation = {},
            applyPredictedLocation = {},
            ticker = scheduler
        )
        setMotorFix(controller)
        controller.start()
        val posts = scheduler.postCount

        repeat(3) { controller.stop() }
        scheduler.runPending()

        assertNull(scheduler.pending)
        assertEquals(posts, scheduler.postCount)
        controller.start()
        assertEquals(0, scheduler.pendingCount)
        controller.stop()
    }

    @Test
    fun `start remains idle before first moving fix`() {
        val scheduler = RecordingFusionTickerScheduler()
        val controller = HomeMapFusionController(
            isFusionEnabled = { true },
            vehicleSpeedSample = { null },
            applyRealLocation = {},
            applyPredictedLocation = {},
            ticker = scheduler
        )

        repeat(3) { controller.start() }

        assertNull(scheduler.pending)
        assertEquals(0, scheduler.postCount)
        controller.stop()
    }

    @Test
    fun `tick delivered after stop cannot predict or rearm`() {
        val scheduler = RecordingFusionTickerScheduler()
        val controller = HomeMapFusionController(
            isFusionEnabled = { true },
            vehicleSpeedSample = { error("Stopped tick must not read speed") },
            applyRealLocation = {},
            applyPredictedLocation = { error("Stopped tick must not publish") },
            ticker = scheduler
        )
        setMotorFix(controller)
        controller.start()
        val delivered = requireNotNull(scheduler.pending)

        controller.stop()
        delivered.run()

        assertNull(scheduler.pending)
        assertEquals(1, scheduler.postCount)
    }

    @Test
    fun `zero speed fix leaves started controller idle`() {
        val scheduler = RecordingFusionTickerScheduler()
        val controller = HomeMapFusionController(
            isFusionEnabled = { true },
            vehicleSpeedSample = { null },
            applyRealLocation = {},
            applyPredictedLocation = {},
            ticker = scheduler
        )
        setMotorFix(controller, speedMps = 0f)

        controller.start()

        assertNull(scheduler.pending)
        assertEquals(0, scheduler.postCount)
        controller.stop()
    }

    @Test
    fun `start with fusion disabled drops old movement before reenabling`() {
        var enabled = false
        val scheduler = RecordingFusionTickerScheduler()
        val controller = HomeMapFusionController(
            isFusionEnabled = { enabled },
            vehicleSpeedSample = { null },
            applyRealLocation = {},
            applyPredictedLocation = {},
            ticker = scheduler
        )
        setMotorFix(controller)

        controller.start()
        enabled = true
        controller.start()

        assertNull(scheduler.pending)
        assertEquals(0, scheduler.postCount)
        controller.stop()
    }

    private fun setMotorFix(controller: HomeMapFusionController, speedMps: Float = 10f) {
        val adapter = controller.javaClass.getDeclaredField("adapter").apply { isAccessible = true }
            .get(controller) as LocationFusionAdapter
        // Scheduler tests need only the motor's output; GPS/Location integration runs on Android.
        adapter.javaClass.getDeclaredField("lastFix").apply { isAccessible = true }.set(adapter,
            LocationFusionEngine.Fix(40.0, -3.7, 0f, speedMps, 1_000L,
                LocationFusionEngine.Source.GPS_CORRECTED, FusionState.GPS_RELIABLE))
    }

    private class RecordingFusionTickerScheduler : FusionTickerScheduler {
        private val tasks = mutableListOf<Runnable>()
        val pending: Runnable? get() = tasks.singleOrNull()
        val pendingCount: Int get() = tasks.size
        var postCount = 0
        var lastDelayMs: Long = -1L

        override fun postDelayed(task: Runnable, delayMs: Long) {
            tasks += task
            postCount++
            lastDelayMs = delayMs
        }

        override fun removeCallbacks(task: Runnable) {
            tasks.removeAll { it === task }
        }

        fun runPending() {
            if (tasks.isNotEmpty()) tasks.removeAt(0).run()
        }
    }
}
