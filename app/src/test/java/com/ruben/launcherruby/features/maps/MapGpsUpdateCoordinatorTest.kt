package com.ruben.launcherruby.features.maps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MapGpsUpdateCoordinatorTest {
    @Test
    fun pendingUpdatesAreCoalescedIntoLatestValue() {
        val scheduled = mutableListOf<Runnable>()
        val delivered = mutableListOf<Int>()
        val coordinator = MapGpsUpdateCoordinator<Int>(
            schedule = { runnable -> scheduled.add(runnable) },
            deliver = delivered::add
        )

        coordinator.submit(1)
        coordinator.submit(2)
        coordinator.submit(3)

        assertEquals(1, scheduled.size)
        scheduled.removeAt(0).run()
        assertEquals(listOf(3), delivered)
    }

    @Test
    fun updateSubmittedDuringDeliverySchedulesAnotherFrame() {
        val scheduled = mutableListOf<Runnable>()
        val delivered = mutableListOf<Int>()
        lateinit var coordinator: MapGpsUpdateCoordinator<Int>
        coordinator = MapGpsUpdateCoordinator(
            schedule = { runnable -> scheduled.add(runnable) },
            deliver = { value ->
                delivered.add(value)
                if (value == 1) coordinator.submit(2)
            }
        )

        coordinator.submit(1)
        scheduled.removeAt(0).run()
        scheduled.removeAt(0).run()

        assertEquals(listOf(1, 2), delivered)
    }

    @Test
    fun releaseDropsQueuedAndFutureUpdates() {
        val scheduled = mutableListOf<Runnable>()
        val delivered = mutableListOf<Int>()
        val coordinator = MapGpsUpdateCoordinator<Int>(
            schedule = { runnable -> scheduled.add(runnable) },
            deliver = delivered::add
        )
        coordinator.submit(1)

        coordinator.release()
        scheduled.single().run()
        coordinator.submit(2)

        assertTrue(delivered.isEmpty())
        assertEquals(1, scheduled.size)
    }

    @Test
    fun rejectedScheduleDoesNotBlockLaterRetry() {
        val scheduled = mutableListOf<Runnable>()
        val delivered = mutableListOf<Int>()
        var acceptSchedule = false
        var attempts = 0
        val coordinator = MapGpsUpdateCoordinator<Int>(
            schedule = { runnable ->
                attempts++
                if (acceptSchedule) scheduled.add(runnable) else false
            },
            deliver = delivered::add
        )

        coordinator.submit(1)
        acceptSchedule = true
        coordinator.submit(2)
        scheduled.single().run()

        assertEquals(2, attempts)
        assertEquals(listOf(2), delivered)
    }

    @Test
    fun releaseDuringDeliveryPreventsReschedulingSubsequentSubmit() {
        val scheduled = mutableListOf<Runnable>()
        val delivered = mutableListOf<Int>()
        lateinit var coordinator: MapGpsUpdateCoordinator<Int>
        coordinator = MapGpsUpdateCoordinator(
            schedule = { runnable -> scheduled.add(runnable) },
            deliver = { value ->
                delivered.add(value)
                coordinator.release()
                coordinator.submit(2)
            }
        )

        coordinator.submit(1)
        assertEquals(1, scheduled.size)
        scheduled.removeAt(0).run()

        assertEquals(listOf(1), delivered)
        assertTrue(scheduled.isEmpty())
    }
}
