package com.ruben.launcherruby.features.weather

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests JVM puros de las decisiones temporales: caducidad y throttle. */
class WeatherPolicyTest {

    private val staleAfter = 3_600_000L // 1 h
    private val throttle = 900_000L     // 15 min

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

    // ── puedePedir ────────────────────────────────────────────────────────

    @Test fun puedePedir_ignorarThrottle_siemprePermite() {
        // Aunque acabe de pedir ahora mismo.
        assertTrue(WeatherPolicy.puedePedir(now = 1000L, lastOkMs = 1000L, lastAttemptMs = 1000L, throttleMs = throttle, ignorarThrottle = true))
    }

    @Test fun puedePedir_dentroDelThrottle_bloquea() {
        val now = 10_000_000L
        assertFalse(WeatherPolicy.puedePedir(now, lastOkMs = now - 1, lastAttemptMs = 0L, throttleMs = throttle, ignorarThrottle = false))
        assertFalse(WeatherPolicy.puedePedir(now, lastOkMs = 0L, lastAttemptMs = now - (throttle - 1), throttleMs = throttle, ignorarThrottle = false))
    }

    @Test fun puedePedir_enElLimite_oDespues_permite() {
        val now = 10_000_000L
        assertTrue(WeatherPolicy.puedePedir(now, lastOkMs = now - throttle, lastAttemptMs = 0L, throttleMs = throttle, ignorarThrottle = false))
        assertTrue(WeatherPolicy.puedePedir(now, lastOkMs = now - throttle - 1, lastAttemptMs = 0L, throttleMs = throttle, ignorarThrottle = false))
    }

    @Test fun puedePedir_usaElMaximoDeOkYIntento() {
        val now = 10_000_000L
        // OK antiguo (permitiría) pero un INTENTO reciente debe bloquear igual.
        assertFalse(
            WeatherPolicy.puedePedir(
                now,
                lastOkMs = now - throttle - 100_000L,
                lastAttemptMs = now - 1,
                throttleMs = throttle,
                ignorarThrottle = false
            )
        )
    }

    @Test fun puedePedir_ignoraOkFuturoPeroUsaIntentoActual() {
        val now = 10_000_000L
        assertFalse(WeatherPolicy.puedePedir(now, now + 3_600_000L, now - 1L, throttle, false))
    }

    @Test fun puedePedir_siOkEIntentoEstanMuyEnElFuturo_permite() {
        val now = 10_000_000L
        assertTrue(WeatherPolicy.puedePedir(now, now + 3_600_000L, now + 7_200_000L, throttle, false))
    }
}
