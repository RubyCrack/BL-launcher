package com.ruben.launcherruby.features.weather

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests JVM puros de las decisiones temporales: caducidad y throttle. */
class WeatherPolicyTest {

    private val staleAfter = 3_600_000L // 1 h

    // ── isStale ───────────────────────────────────────────────────────────

    @Test fun isStale_timestampInexistente_esStale() {
        assertTrue(WeatherPolicy.isStale(now = 1_000_000L, timestampMs = 0L, staleAfterMs = staleAfter))
        assertTrue(WeatherPolicy.isStale(now = 1_000_000L, timestampMs = -5L, staleAfterMs = staleAfter))
    }

    @Test fun isStale_recientes_noEsStale() {
        val now = 10_000_000L
        assertFalse(WeatherPolicy.isStale(now, timestampMs = now - 1, staleAfterMs = staleAfter))
        assertFalse(WeatherPolicy.isStale(now, timestampMs = now - (staleAfter - 1), staleAfterMs = staleAfter))
    }

    @Test fun isStale_enElLimite_noEsStale_peroUnMsDespuesSi() {
        val now = 10_000_000L
        // now - ts == staleAfter → NO stale (la condición es estrictamente >).
        assertFalse(WeatherPolicy.isStale(now, timestampMs = now - staleAfter, staleAfterMs = staleAfter))
        assertTrue(WeatherPolicy.isStale(now, timestampMs = now - staleAfter - 1, staleAfterMs = staleAfter))
    }

    @Test fun isStale_timestampFuturo_esStale() {
        val now = 10_000_000L
        assertTrue(WeatherPolicy.isStale(now, now + 60_001L, staleAfter))
        assertFalse(WeatherPolicy.isStale(now, now + 60_000L, staleAfter))
    }

    @Test fun restoreUsesNewestActivityAndAcceptsPreBootValues() {
        val now = 10_000_000L
        assertEquals(-2_000L, WeatherPolicy.restoreActivityElapsedMs(now, 5_000L, now - 10_000L, now - 7_000L))
        assertEquals(-2_000L, WeatherPolicy.restoreActivityElapsedMs(now, 5_000L, now - 7_000L, now - 10_000L))
    }

    @Test fun restoreClampsMinorClockSkewAndKeepsElapsedZero() {
        val now = 10_000_000L
        assertEquals(0L, WeatherPolicy.restoreActivityElapsedMs(now, 0L, 0L, now))
        assertEquals(0L, WeatherPolicy.restoreActivityElapsedMs(now, 0L, 0L, now + 60_000L))
    }

    @Test fun restoreIgnoresMissingAndSignificantlyFutureTimestamps() {
        val now = 10_000_000L
        assertEquals(999L, WeatherPolicy.restoreActivityElapsedMs(now, 1_000L, now + 60_001L, now - 1L))
        assertNull(WeatherPolicy.restoreActivityElapsedMs(now, 1_000L, now + 60_001L, 0L))
    }
}
