package com.ruben.launcherruby.core.diagnostics.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GpsRateSummaryWindowTest {

    @Test fun emitsMinAverageAndMaxAfterWindow() {
        val window = GpsRateSummaryWindow(windowMs = 10_000L)
        assertNull(window.add(nowMs = 0L, callbackIntervalMs = 900L, fixIntervalMs = 950L))
        assertNull(window.add(nowMs = 5_000L, callbackIntervalMs = 1_100L, fixIntervalMs = 1_050L))

        val summary = window.add(nowMs = 10_000L, callbackIntervalMs = 1_000L, fixIntervalMs = 1_000L)!!

        assertEquals(3, summary.samples)
        assertEquals(900L, summary.callbackMinMs)
        assertEquals(1_000L, summary.callbackAverageMs)
        assertEquals(1_100L, summary.callbackMaxMs)
        assertEquals(950L, summary.fixMinMs)
        assertEquals(1_000L, summary.fixAverageMs)
        assertEquals(1_050L, summary.fixMaxMs)
    }

    @Test fun invalidIntervalsAreExcluded() {
        val window = GpsRateSummaryWindow(windowMs = 1_000L)
        assertNull(window.add(nowMs = 0L, callbackIntervalMs = -1L, fixIntervalMs = -1L))
        val summary = window.add(nowMs = 1_000L, callbackIntervalMs = 1_000L, fixIntervalMs = 1_000L)!!
        assertEquals(1, summary.samples)
    }

    @Test fun resetStartsANewIndependentWindow() {
        val window = GpsRateSummaryWindow(windowMs = 1_000L)
        assertNull(window.add(nowMs = 0L, callbackIntervalMs = 100L, fixIntervalMs = 100L))

        window.reset()

        assertNull(window.add(nowMs = 5_000L, callbackIntervalMs = 900L, fixIntervalMs = 900L))
        val summary = window.add(nowMs = 6_000L, callbackIntervalMs = 1_100L, fixIntervalMs = 1_100L)!!
        assertEquals(2, summary.samples)
        assertEquals(900L, summary.callbackMinMs)
    }
}
