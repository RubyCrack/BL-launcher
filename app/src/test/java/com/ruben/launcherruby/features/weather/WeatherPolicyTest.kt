package com.ruben.launcherruby.features.weather

import com.ruben.launcherruby.core.time.ClockSanity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests JVM puros de las decisiones temporales: caducidad y throttle. */
class WeatherPolicyTest {

    private val staleAfter = 3_600_000L // 1 h
    private val plausibleNow = ClockSanity.MIN_PLAUSIBLE_EPOCH_MS + 10_000_000L

    // ── isStale ───────────────────────────────────────────────────────────

    @Test fun isStale_timestampInexistenteOImplausible_esStale() {
        val rtc2018 = 1_528_027_200_000L
        assertTrue(WeatherPolicy.isStale(now = plausibleNow, timestampMs = 0L, staleAfterMs = staleAfter))
        assertTrue(WeatherPolicy.isStale(now = plausibleNow, timestampMs = -5L, staleAfterMs = staleAfter))
        assertTrue(WeatherPolicy.isStale(now = rtc2018, timestampMs = rtc2018 - 1_000L, staleAfterMs = staleAfter))
        assertTrue(WeatherPolicy.isStale(now = plausibleNow, timestampMs = rtc2018, staleAfterMs = staleAfter))
    }

    @Test fun isStale_recientes_noEsStale() {
        val now = plausibleNow
        assertFalse(WeatherPolicy.isStale(now, timestampMs = now - 1, staleAfterMs = staleAfter))
        assertFalse(WeatherPolicy.isStale(now, timestampMs = now - (staleAfter - 1), staleAfterMs = staleAfter))
    }

    @Test fun isStale_enElLimite_noEsStale_peroUnMsDespuesSi() {
        val now = plausibleNow
        // now - ts == staleAfter → NO stale (la condición es estrictamente >).
        assertFalse(WeatherPolicy.isStale(now, timestampMs = now - staleAfter, staleAfterMs = staleAfter))
        assertTrue(WeatherPolicy.isStale(now, timestampMs = now - staleAfter - 1, staleAfterMs = staleAfter))
    }

    @Test fun isStale_timestampFuturo_esStale() {
        val now = plausibleNow
        assertTrue(WeatherPolicy.isStale(now, now + 60_001L, staleAfter))
        assertFalse(WeatherPolicy.isStale(now, now + 60_000L, staleAfter))
    }

    @Test fun restoreUsesNewestActivityAndAcceptsPreBootValues() {
        val now = plausibleNow
        assertEquals(-2_000L, WeatherPolicy.restoreActivityElapsedMs(now, 5_000L, now - 10_000L, now - 7_000L))
        assertEquals(-2_000L, WeatherPolicy.restoreActivityElapsedMs(now, 5_000L, now - 7_000L, now - 10_000L))
    }

    @Test fun restoreClampsMinorClockSkewAndKeepsElapsedZero() {
        val now = plausibleNow
        assertEquals(0L, WeatherPolicy.restoreActivityElapsedMs(now, 0L, 0L, now))
        assertEquals(0L, WeatherPolicy.restoreActivityElapsedMs(now, 0L, 0L, now + 60_000L))
    }

    @Test fun restoreIgnoresMissingImplausibleAndSignificantlyFutureTimestamps() {
        val now = plausibleNow
        val rtc2018 = 1_528_027_200_000L
        assertEquals(999L, WeatherPolicy.restoreActivityElapsedMs(now, 1_000L, now + 60_001L, now - 1L))
        assertNull(WeatherPolicy.restoreActivityElapsedMs(now, 1_000L, now + 60_001L, 0L))
        assertNull(WeatherPolicy.restoreActivityElapsedMs(rtc2018, 1_000L, rtc2018 - 1_000L, rtc2018 - 500L))
        assertNull(WeatherPolicy.restoreActivityElapsedMs(now, 1_000L, rtc2018, 0L))
    }
}
