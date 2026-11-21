package com.ruben.launcherruby.ui.common

import java.util.function.Consumer
import java.util.function.LongSupplier
import java.util.function.ObjLongConsumer
import org.junit.Assert.*
import org.junit.Test

class ViewFrameSchedulerTest {
    @Test fun interleavedThirtyThreeMsProducersShareAStrictThirtyFpsBudget() =
        checkInterleavedBurst(producerInterval = 33L, frameInterval = 34L, maximumFps = 30)

    @Test fun interleavedFiftyMsProducersShareAStrictTwentyFpsBudget() =
        checkInterleavedBurst(producerInterval = 50L, frameInterval = 50L, maximumFps = 20)

    @Test fun finalSpeedAndBearingAreDeliveredWithoutAnotherProducerEvent() {
        val loop = Loop(34L)
        loop.speed = 42
        loop.scheduler.request()
        loop.advanceTo(1_001L)
        loop.bearing = 90f
        loop.scheduler.request()
        loop.advanceTo(1_002L)
        loop.speed = 214
        loop.bearing = 359f
        repeat(20) { loop.scheduler.request() }
        assertEquals(1, loop.frames.size)
        assertEquals(1, loop.pending.size)
        assertEquals(1, loop.posts)
        assertEquals(0, loop.removals)
        loop.advanceTo(1_033L)
        assertEquals(1, loop.frames.size)
        loop.advanceTo(1_034L)
        assertEquals(Frame(1_034L, 214, 359f), loop.frames.last())
        assertTrue(loop.pending.isEmpty())
    }

    @Test fun warmingPreservesTheLastAdmissionAndMovesThePendingDeadline() {
        val loop = Loop(34L)
        loop.scheduler.request()
        loop.advanceTo(1_010L)
        loop.speed = 99
        loop.scheduler.request()
        loop.advanceTo(1_020L)
        loop.scheduler.updateInterval(50L)
        loop.advanceTo(1_049L)
        assertEquals(1, loop.frames.size)
        loop.advanceTo(1_050L)
        assertEquals(Frame(1_050L, 99, null), loop.frames.last())
        assertTrue(loop.pending.isEmpty())
    }

    @Test fun shorterIntervalDeliversAnAlreadyDueFinalSampleOnce() {
        val loop = Loop(50L)
        loop.scheduler.request()
        loop.advanceTo(1_010L)
        loop.speed = 180
        loop.scheduler.request()
        loop.advanceTo(1_040L)
        loop.scheduler.updateInterval(34L)
        assertEquals(Frame(1_040L, 180, null), loop.frames.last())
        loop.advanceTo(1_100L)
        assertEquals(2, loop.frames.size)
    }

    @Test fun hotFlushesPendingDataAndSubsequentCriticalValuesImmediately() {
        val loop = Loop(34L)
        loop.scheduler.request()
        loop.advanceTo(1_001L)
        loop.speed = 99
        loop.scheduler.request()
        loop.advanceTo(1_002L)
        loop.scheduler.updateInterval(null)
        assertEquals(Frame(1_002L, 99, null), loop.frames.last())
        assertTrue(loop.pending.isEmpty())
        loop.advanceTo(1_003L)
        loop.speed = 214
        loop.bearing = 1f
        loop.scheduler.request()
        assertEquals(Frame(1_003L, 214, 1f), loop.frames.last())
        assertTrue(loop.pending.isEmpty())
        loop.advanceTo(1_004L)
        loop.scheduler.updateInterval(50L)
        assertTrue(loop.pending.isEmpty())
        loop.advanceTo(1_005L)
        assertEquals(3, loop.frames.size)
        loop.speed = 220
        loop.scheduler.request()
        loop.advanceTo(1_052L)
        assertEquals(3, loop.frames.size)
        loop.advanceTo(1_053L)
        assertEquals(Frame(1_053L, 220, 1f), loop.frames.last())
        assertEquals(4, loop.frames.size)
    }

    @Test fun updateIntervalDoesNotInvalidateWhenIdle() {
        val loop = Loop(34L)
        loop.scheduler.updateInterval(50L)
        loop.scheduler.updateInterval(null)
        loop.scheduler.updateInterval(34L)
        assertTrue(loop.frames.isEmpty())
        assertTrue(loop.pending.isEmpty())

        loop.scheduler.request()
        assertEquals(1, loop.frames.size)
        assertTrue(loop.pending.isEmpty())

        loop.advanceTo(1_010L)
        loop.scheduler.updateInterval(50L)
        loop.scheduler.updateInterval(null)
        loop.scheduler.updateInterval(34L)
        loop.advanceTo(1_200L)
        assertEquals(1, loop.frames.size)
        assertTrue(loop.pending.isEmpty())
    }

    @Test fun cancellationRemovesTheFinalCallbackAndResumeUsesTheLatestData() {
        val loop = Loop(34L)
        loop.scheduler.request()
        loop.advanceTo(1_001L)
        loop.scheduler.request()
        loop.visible = false
        loop.scheduler.cancel()
        loop.speed = 214
        loop.bearing = null
        loop.scheduler.request()
        loop.scheduler.updateInterval(50L)
        loop.advanceTo(2_000L)
        assertEquals(1, loop.frames.size)
        assertTrue(loop.pending.isEmpty())
        loop.visible = true
        loop.scheduler.request()
        assertEquals(Frame(2_000L, 214, null), loop.frames.last())
    }

    @Test fun backwardsClockReplacesTheOldDeadlineWithoutNegativeDelays() {
        val loop = Loop(34L)
        loop.scheduler.request()
        loop.advanceTo(1_001L)
        loop.scheduler.request()
        loop.now = 900L
        loop.speed = 99
        loop.scheduler.request()
        assertEquals(Frame(900L, 99, null), loop.frames.last())
        assertTrue(loop.pending.isEmpty())
        loop.now = 901L
        loop.scheduler.request()
        assertEquals(listOf(934L), loop.pending.values.toList())
    }

    private fun checkInterleavedBurst(producerInterval: Long, frameInterval: Long, maximumFps: Int) {
        val loop = Loop(frameInterval)
        for (time in 0L until 5_000L) {
            loop.advanceTo(1_000L + time)
            if (time % producerInterval == 0L) {
                loop.speed++
                loop.scheduler.request()
            }
            if (time % producerInterval == producerInterval / 2L) {
                loop.bearing = (time % 360).toFloat()
                loop.scheduler.request()
            }
        }
        loop.advanceTo(6_100L)
        assertEquals(loop.speed, loop.frames.last().speed)
        assertEquals(loop.bearing, loop.frames.last().bearing)
        assertTrue(loop.pending.isEmpty())
        for ((before, after) in loop.frames.zipWithNext()) assertTrue(after.time - before.time >= frameInterval)
        for (frame in loop.frames) {
            val count = loop.frames.count { it.time >= frame.time && it.time < frame.time + 1_000L }
            assertTrue("$count admissions in a second; budget=$maximumFps", count <= maximumFps)
        }
    }

    private data class Frame(val time: Long, val speed: Int, val bearing: Float?)

    private class Loop(interval: Long) {
        var now = 1_000L
        var speed = 0
        var bearing: Float? = null
        var visible = true
        var posts = 0
        var removals = 0
        val frames = mutableListOf<Frame>()
        val pending = mutableMapOf<Runnable, Long>()
        val scheduler = ViewFrameScheduler(interval, { visible }, LongSupplier { now },
            Runnable { frames += Frame(now, speed, bearing) },
            ObjLongConsumer { task, delay ->
                assertTrue("Only positive delays may be queued", delay > 0L)
                posts++
                pending[task] = now + delay
            }, Consumer { removals++; pending.remove(it) })

        fun advanceTo(target: Long) {
            while (true) {
                val next = pending.minByOrNull { it.value } ?: break
                if (next.value > target) break
                pending.remove(next.key)
                now = next.value
                next.key.run()
            }
            now = target
        }
    }
}
