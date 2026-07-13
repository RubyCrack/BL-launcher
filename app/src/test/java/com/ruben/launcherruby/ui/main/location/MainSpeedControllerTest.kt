package com.ruben.launcherruby.ui.main.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainSpeedControllerTest {
    @Test
    fun disabledGpsShowsUnavailableWithoutStartingSource() {
        val source = FakeSpeedLocationSource()
        val values = mutableListOf<String>()
        val controller = MainSpeedController(source)

        controller.start(enabled = false, visible = true, values::add)

        assertEquals(listOf("--"), values)
        assertFalse(source.started)
    }

    @Test
    fun locationSpeedIsConvertedFromMetersPerSecondToKilometersPerHour() {
        val source = FakeSpeedLocationSource()
        val values = mutableListOf<String>()
        val controller = MainSpeedController(source)
        controller.start(enabled = true, visible = true, values::add)

        source.emit(10f)

        assertEquals(listOf("36"), values)
    }

    @Test
    fun hiddenSpeedometerDoesNotPublishLocationUpdates() {
        val source = FakeSpeedLocationSource()
        val values = mutableListOf<String>()
        val controller = MainSpeedController(source)
        controller.start(enabled = true, visible = false, values::add)

        source.emit(10f)

        assertTrue(values.isEmpty())
    }

    @Test
    fun stopUnregistersSourceAndDropsCallback() {
        val source = FakeSpeedLocationSource()
        val values = mutableListOf<String>()
        val controller = MainSpeedController(source)
        controller.start(enabled = true, visible = true, values::add)

        controller.stop()
        source.emit(10f)

        assertTrue(source.stopped)
        assertTrue(values.isEmpty())
    }

    private class FakeSpeedLocationSource : SpeedLocationSource {
        var started = false
        var stopped = false
        private var listener: ((Float) -> Unit)? = null

        override fun start(
            intervalMs: Long,
            minDistanceMeters: Float,
            onSpeedMetersPerSecond: (Float) -> Unit
        ) {
            started = true
            stopped = false
            listener = onSpeedMetersPerSecond
        }

        override fun stop() {
            stopped = true
            listener = null
        }

        fun emit(speedMetersPerSecond: Float) {
            listener?.invoke(speedMetersPerSecond)
        }
    }
}
