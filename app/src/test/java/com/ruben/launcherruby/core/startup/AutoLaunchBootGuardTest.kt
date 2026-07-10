package com.ruben.launcherruby.core.startup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * El launcher no está firmado con la plataforma, así que el LMK se lo lleva en
 * cuanto el usuario pasa un rato en otra app. Al reabrirlo hay un arranque en
 * frío completo: el guard estático de auto-launch nace vacío y Spotify se
 * relanza como si acabaras de encender el coche.
 *
 * El guard debe durar lo que dura el ARRANQUE del sistema, no lo que dura el
 * proceso.
 */
class AutoLaunchBootGuardTest {

    private companion object {
        const val ARRANQUE_A = "0f7c2e14-9a1b-4c3d-8e5f-1a2b3c4d5e6f"
        const val ARRANQUE_B = "9d8c7b6a-5432-1098-7654-3210fedcba98"
    }

    @Test
    fun `mismo arranque - ya se ejecuto, no relanzar`() {
        assertTrue(AutoLaunchBootGuard.yaEjecutadoEnEsteArranque(ARRANQUE_A, ARRANQUE_A))
    }

    @Test
    fun `reinicio de la radio - arranque distinto, vuelve a lanzar`() {
        assertFalse(AutoLaunchBootGuard.yaEjecutadoEnEsteArranque(ARRANQUE_A, ARRANQUE_B))
    }

    @Test
    fun `sin guard guardado - nunca se ejecuto, lanzar`() {
        assertFalse(AutoLaunchBootGuard.yaEjecutadoEnEsteArranque(null, ARRANQUE_A))
        assertFalse(AutoLaunchBootGuard.yaEjecutadoEnEsteArranque("", ARRANQUE_A))
    }

    /**
     * Degradación OPUESTA a la de [BootSessionPolicy.esMismoArranque]: si la ROM no
     * expone /proc, esa política conserva la sesión (null -> true) porque el riesgo
     * es re-preguntar el perfil. Aquí el riesgo es el contrario — dar por ejecutado
     * un auto-launch que nunca ocurrió dejaría al usuario SIN música para siempre —
     * así que sin boot id volvemos al comportamiento histórico: guard solo en memoria.
     */
    @Test
    fun `sin boot id legible - no se puede afirmar que ya se ejecuto`() {
        assertFalse(AutoLaunchBootGuard.yaEjecutadoEnEsteArranque(ARRANQUE_A, null))
        assertFalse(AutoLaunchBootGuard.yaEjecutadoEnEsteArranque(ARRANQUE_A, ""))
    }

    @Test
    fun `sin boot id ni guard - lanzar`() {
        assertFalse(AutoLaunchBootGuard.yaEjecutadoEnEsteArranque(null, null))
    }

    @Test
    fun `solo persiste el guard si alguna app se lanzo`() {
        assertFalse(AutoLaunchBootGuard.debeMarcarComoEjecutado(false, false))
        assertTrue(AutoLaunchBootGuard.debeMarcarComoEjecutado(true, false))
        assertTrue(AutoLaunchBootGuard.debeMarcarComoEjecutado(false, true))
    }
}
