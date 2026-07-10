package com.ruben.launcherruby.core.startup

/**
 * ¿Ya se hizo el auto-launch de apps en el arranque actual de la radio?
 *
 * Por qué existe: el guard vivía solo en un `companion object` de
 * HomeAutoLaunchController, es decir, en ámbito de PROCESO. Como el launcher no
 * está firmado con la plataforma, `android:persistent` se ignora y el LMK lo
 * mata en cuanto el usuario pasa un rato en otra app. Al volver al launcher hay
 * un arranque en frío: el set nace vacío, `schedulePostStartup()` no ve marca
 * previa y relanza Spotify a los 4,5 s. Para el usuario la música "vuelve sola"
 * al entrar por primera vez (regresión de campo 2026-07-10).
 *
 * El boot id del kernel (ver [BootSessionPolicy.leerBootIdActual]) es lo único
 * fiable aquí: el reloj de pared NO sirve, porque en esta radio el HAL GPS lo
 * mueve a 2018 al primer fix.
 */
object AutoLaunchBootGuard {

    /**
     * OJO: la degradación es la INVERSA de [BootSessionPolicy.esMismoArranque].
     * Allí, sin boot id legible se conserva la sesión (el coste de equivocarse es
     * volver a preguntar el perfil). Aquí, dar por ejecutado un auto-launch que
     * nunca ocurrió dejaría al usuario sin música para siempre en esa ROM, así
     * que sin boot id devolvemos false y el guard vuelve a ser solo de proceso —
     * el comportamiento histórico, sin regresión.
     */
    fun yaEjecutadoEnEsteArranque(storedBootId: String?, currentBootId: String?): Boolean = when {
        currentBootId.isNullOrBlank() -> false
        storedBootId.isNullOrBlank() -> false
        else -> storedBootId == currentBootId
    }

    fun debeMarcarComoEjecutado(firstLaunchSucceeded: Boolean, secondLaunchSucceeded: Boolean): Boolean =
        firstLaunchSucceeded || secondLaunchSucceeded
}
