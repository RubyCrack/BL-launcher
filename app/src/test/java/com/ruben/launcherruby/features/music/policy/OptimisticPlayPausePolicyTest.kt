package com.ruben.launcherruby.features.music.policy

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OptimisticPlayPausePolicyTest {

    @Test fun delayedConfirmationIsBoundedByRollback() {
        policy.onToggleRequested(displayedPlaying = true, nowMs = 0L)
        assertFalse(policy.resolveDisplayedPlaying(realPlaying = true, nowMs = 100L))
        policy.onToggleRequested(displayedPlaying = false, nowMs = 100L)
        assertTrue(policy.resolveDisplayedPlaying(realPlaying = false, nowMs = 200L))
        assertTrue(policy.resolveDisplayedPlaying(realPlaying = false, nowMs = 1_599L))
        assertFalse(policy.resolveDisplayedPlaying(realPlaying = false, nowMs = 1_600L))
        assertFalse(policy.resolveDisplayedPlaying(realPlaying = false, nowMs = 1_601L))
    }

    private val policy = OptimisticPlayPausePolicy()

    @Test
    fun `sin expectativa devuelve el estado real`() {
        assertFalse(policy.resolveDisplayedPlaying(realPlaying = false, nowMs = 0L))
        assertTrue(policy.resolveDisplayedPlaying(realPlaying = true, nowMs = 0L))
    }

    @Test
    fun `tras el toque muestra el estado esperado aunque el real no haya cambiado`() {
        policy.onToggleRequested(displayedPlaying = false, nowMs = 0L)
        assertTrue(policy.resolveDisplayedPlaying(realPlaying = false, nowMs = 100L))
    }

    @Test
    fun `la confirmacion de la sesion limpia la expectativa`() {
        policy.onToggleRequested(displayedPlaying = false, nowMs = 0L)
        // La sesión confirma: real pasa a true.
        assertTrue(policy.resolveDisplayedPlaying(realPlaying = true, nowMs = 300L))
        // Expectativa limpia: si el real vuelve a false (pausa externa), se muestra real.
        assertFalse(policy.resolveDisplayedPlaying(realPlaying = false, nowMs = 400L))
    }

    @Test
    fun `sin confirmacion revierte al estado real al vencer la ventana`() {
        policy.onToggleRequested(displayedPlaying = false, nowMs = 0L)
        val despuesDeVentana = OptimisticPlayPausePolicy.WINDOW_MS
        assertFalse(policy.resolveDisplayedPlaying(realPlaying = false, nowMs = despuesDeVentana))
        // Y queda limpia: no vuelve a mostrar el esperado.
        assertFalse(policy.resolveDisplayedPlaying(realPlaying = false, nowMs = despuesDeVentana + 1))
    }

    @Test
    fun `doble toque cancela la expectativa pendiente`() {
        policy.onToggleRequested(displayedPlaying = false, nowMs = 0L)          // espera true
        policy.onToggleRequested(displayedPlaying = true, nowMs = 200L)         // usuario cancela: espera false
        // real sigue false == esperado → confirmación instantánea, se muestra real.
        assertFalse(policy.resolveDisplayedPlaying(realPlaying = false, nowMs = 250L))
    }

    @Test
    fun `reset limpia la expectativa`() {
        policy.onToggleRequested(displayedPlaying = false, nowMs = 0L)
        policy.reset()
        assertFalse(policy.resolveDisplayedPlaying(realPlaying = false, nowMs = 100L))
    }
}
