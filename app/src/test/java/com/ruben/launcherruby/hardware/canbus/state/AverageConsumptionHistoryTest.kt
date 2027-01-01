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
    @Test fun wrongPreferenceTypeDoesNotStopNewSamples() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        prefs.edit().putInt(Prefs.Key.FUEL_AVERAGE_HISTORY, 42).commit()
        try {
            val history = AverageConsumptionHistory(context)
            val sample = InstantConsumptionReading(6f, ConsumptionSource.RAISE_PSA)
            history.update(1_000, 10_000, sample, 60.0)
            assertNull(history.reading)
            history.update(2_000, 11_000, sample, 60.0)
            assertEquals(6f, history.reading!!.litersPer100Km, 0.001f)
        } finally { prefs.edit().remove(Prefs.Key.FUEL_AVERAGE_HISTORY).commit() }
    }

    @Test fun inconsistentSavedTotalsCannotContaminateTheNextDrive() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val sample = InstantConsumptionReading(6f, ConsumptionSource.RAISE_PSA)
        try {
            for (totals in listOf(""""distance":100.0""", """"distance":0.0,"liters":5.0""",
                """"distance":100.0,"liters":500.0""")) {
                val stored = """{"value":7.0,"unit":"L/100km","source":"RAISE_PSA","estimated":true,"at":10000,$totals}"""
                prefs.edit().putString(Prefs.Key.FUEL_AVERAGE_HISTORY, stored).commit()
                val history = AverageConsumptionHistory(context)
                history.update(1_000, 11_000, sample, 60.0)
                history.update(2_000, 12_000, sample, 60.0)
                assertEquals(totals, 6f, history.reading!!.litersPer100Km, 0.001f)
            }
        } finally { prefs.edit().remove(Prefs.Key.FUEL_AVERAGE_HISTORY).commit() }
    }

    @Test fun legacyTorqueHistoryIsRetainedWithoutPublishingUnverifiedUnits() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        val stored = """{"value":7.0,"unit":"L/100km","source":"TORQUE","estimated":false,"at":10000,"distance":0.0,"liters":0.0}"""
        prefs.edit().putString(Prefs.Key.FUEL_AVERAGE_HISTORY, stored).commit()
        try {
            val history = AverageConsumptionHistory(context)
            history.update(20_000, 30_000, null, null)
            assertNull(history.reading)
            assertEquals(stored, prefs.getString(Prefs.Key.FUEL_AVERAGE_HISTORY, null))
        } finally { prefs.edit().remove(Prefs.Key.FUEL_AVERAGE_HISTORY).commit() }
    }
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
            first.update(1_000, 10_000, sample, 60.0)
            first.update(2_000, 11_000, sample, 60.0)
            assertEquals(6f, first.reading!!.litersPer100Km, 0.001f)
            val restored = AverageConsumptionHistory(context)
            restored.update(100_000, 200_000, null, null)
            assertTrue(restored.reading!!.historical)
            assertEquals(11_000, restored.reading!!.recordedAtMs)
            val next = sample.copy(litersPer100Km = 8f)
            restored.update(101_000, 201_000, next, 60.0)
            assertTrue(restored.reading!!.historical)
            restored.update(102_000, 202_000, next, 60.0)
            assertFalse(restored.reading!!.historical)
            assertEquals(7f, restored.reading!!.litersPer100Km, 0.001f)
        } finally { prefs.edit().remove(Prefs.Key.FUEL_AVERAGE_HISTORY).commit() }
    }

    @Test fun pausePreventsIntegratingAcrossBriefAccOffGap() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(Prefs.FILE, Context.MODE_PRIVATE)
        prefs.edit().remove(Prefs.Key.FUEL_AVERAGE_HISTORY).commit()
        val sample = InstantConsumptionReading(8f, ConsumptionSource.RAISE_PSA)
        try {
            val history = AverageConsumptionHistory(context)
            history.update(1_000, 10_000, sample, 60.0)
            history.update(2_000, 11_000, sample, 60.0)
            assertEquals(8f, history.reading!!.litersPer100Km, 0.001f)
            val oldEpoch = history.sampleEpoch
            history.pause()
            assertEquals(0L, history.readingElapsedMs)
            assertTrue(history.isStale(1_000L))
            history.update(2_500, 11_500, sample, 60.0, oldEpoch)
            history.update(3_000, 12_000, sample, 100.0)
            assertTrue(history.reading!!.historical)
            history.update(4_000, 13_000, sample, 100.0)
            assertEquals(4_000L, history.readingElapsedMs)
        } finally { prefs.edit().remove(Prefs.Key.FUEL_AVERAGE_HISTORY).commit() }
    }
}
