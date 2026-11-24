package com.ruben.launcherruby.core.time

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Valores tomados del log real canbus_2026-07-10_00-07-26.txt, donde el primer
 * fix GPS metió la hora del firmware del módulo GNSS (2018-06-03) en el reloj
 * del sistema y tumbó TLS durante el resto del trayecto.
 */
class ClockSanityTest {

    private companion object {
        const val WALL_2026 = 1_783_634_850_897L // 2026-07-09T22:07:30Z
        const val WALL_2018 = 1_528_040_975_055L // 2018-06-03T15:49:35Z
    }

    @Test
    fun `la fecha del firmware GNSS de 2018 es implausible`() {
        assertTrue(ClockSanity.isImplausible(WALL_2018))
    }

    @Test
    fun `la fecha real del trayecto es plausible`() {
        assertFalse(ClockSanity.isImplausible(WALL_2026))
    }

    @Test
    fun `el suelo y el techo de plausibilidad son inclusivos`() {
        assertFalse(ClockSanity.isImplausible(ClockSanity.MIN_PLAUSIBLE_EPOCH_MS))
        assertTrue(ClockSanity.isImplausible(ClockSanity.MIN_PLAUSIBLE_EPOCH_MS - 1))
        assertFalse(ClockSanity.isImplausible(ClockSanity.MAX_PLAUSIBLE_EPOCH_MS))
        assertTrue(ClockSanity.isImplausible(ClockSanity.MAX_PLAUSIBLE_EPOCH_MS + 1))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `driftMs rechaza reloj monotonico en retroceso`() {
        val base = ClockSanity.Baseline(wallMs = WALL_2026, elapsedMs = 10_000L)
        ClockSanity.driftMs(base, nowWallMs = WALL_2026, nowElapsedMs = 9_999L)
    }

    @Test
    fun `sin salto el drift es cero`() {
        val base = ClockSanity.Baseline(wallMs = WALL_2026, elapsedMs = 302_606L)
        val drift = ClockSanity.driftMs(base, nowWallMs = WALL_2026 + 3_040L, nowElapsedMs = 305_646L)
        assertEquals(0L, drift)
        assertFalse(ClockSanity.isJump(drift))
    }

    @Test
    fun `reproduce el salto del log - primer fix GPS mueve el reloj a 2018`() {
        // +302606ms el reloj era correcto; +305646ms (primer GPS_SAMPLE) marcaba 2018.
        val base = ClockSanity.Baseline(wallMs = WALL_2026, elapsedMs = 302_606L)
        val drift = ClockSanity.driftMs(base, nowWallMs = WALL_2018, nowElapsedMs = 305_646L)

        assertTrue("el reloj retrocede", drift < 0)
        assertTrue(ClockSanity.isJump(drift))
    }

    @Test
    fun `una correccion NTP pequena no cuenta como salto`() {
        val base = ClockSanity.Baseline(wallMs = WALL_2026, elapsedMs = 1_000L)
        val drift = ClockSanity.driftMs(base, nowWallMs = WALL_2026 + 30_000L, nowElapsedMs = 1_000L)
        assertFalse(ClockSanity.isJump(drift))
    }

    @Test
    fun `una correccion mayor que la tolerancia si cuenta como salto`() {
        val base = ClockSanity.Baseline(wallMs = WALL_2026, elapsedMs = 1_000L)
        val drift = ClockSanity.driftMs(base, nowWallMs = WALL_2026 + 90_000L, nowElapsedMs = 1_000L)
        assertTrue(ClockSanity.isJump(drift))
    }
}
