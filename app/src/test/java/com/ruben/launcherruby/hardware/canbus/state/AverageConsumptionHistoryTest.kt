package com.ruben.launcherruby.hardware.canbus.state

import android.app.Application
import android.content.Context
import com.ruben.launcherruby.core.prefs.Prefs
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class AverageConsumptionHistoryTest {
    @Test fun weightsByDistanceAndNeverIntegratesMissingIntervals() {
        val average = FuelAverageAccumulator()
        average.sample(1_000, 36.0, 4.0)
        average.sample(2_000, 36.0, 4.0)
        average.pause()
        average.sample(3_000, 108.0, 8.0)
        average.sample(4_000, 108.0, 8.0)
        assertEquals(7f, average.average!!, 0.0001f)
        val distance = average.distanceKm
        average.sample(20_000, 300.0, 99.0)
        assertEquals(distance, average.distanceKm, 0.0)
        average.sample(21_000, null, 99.0)
        average.sample(22_000, 36.0, Double.NaN)
        assertEquals(distance, average.distanceKm, 0.0)
    }
    @Test fun stationaryAndInvalidSamplesDoNotCreateAnAverage() {
        val average = FuelAverageAccumulator()
        average.sample(1_000, 0.0, 5.0)
        average.sample(2_000, 0.0, 5.0)
        average.sample(3_000, 30.0, -1.0)
        average.sample(4_000, 30.0, 6553.5)
        assertNull(average.average)
    }
    @Test fun restoresLastValueWithoutIntegratingTimeWhileClosed() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        prefs.edit().remove(Prefs.Key.FUEL_AVERAGE_HISTORY).commit()
        val sample = InstantConsumptionReading(6f, ConsumptionSource.RAISE_PSA)
        try {
            val first = AverageConsumptionHistory(context)
            first.update(1_000, 10_000, sample, 60.0, null)
            first.update(2_000, 11_000, sample, 60.0, null)
            assertEquals(6f, first.reading!!.litersPer100Km, 0.001f)
            val restored = AverageConsumptionHistory(context)
            restored.update(100_000, 200_000, null, null, null)
            assertTrue(restored.reading!!.historical)
            assertEquals(11_000, restored.reading!!.recordedAtMs)
            restored.update(101_000, 201_000, sample, 60.0, null)
            assertTrue(restored.reading!!.historical)
            restored.update(102_000, 202_000, sample, 60.0, null)
            assertFalse(restored.reading!!.historical)
            assertEquals(6f, restored.reading!!.litersPer100Km, 0.001f)
        } finally { prefs.edit().remove(Prefs.Key.FUEL_AVERAGE_HISTORY).commit() }
    }
    @Test fun reportedAverageDoesNotRequireInstantaneousPidAndRejectsInvalidData() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        prefs.edit().remove(Prefs.Key.FUEL_AVERAGE_HISTORY).commit()
        try {
            val history = AverageConsumptionHistory(context)
            history.update(1_000, 10_000, null, null, 7f)
            assertEquals(ConsumptionSource.TORQUE, history.reading!!.source)
            assertFalse(history.reading!!.estimated)
            history.update(2_000, 11_000, null, null, Float.NaN)
            assertTrue(history.reading!!.historical)
            assertEquals(7f, history.reading!!.litersPer100Km, 0f)
            history.update(1_500, 10_500, null, null, 99f)
            assertEquals(7f, history.reading!!.litersPer100Km, 0f)
        } finally { prefs.edit().remove(Prefs.Key.FUEL_AVERAGE_HISTORY).commit() }
    }
}
