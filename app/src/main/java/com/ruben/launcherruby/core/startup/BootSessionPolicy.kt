package com.ruben.launcherruby.core.startup

import java.io.File

/**
 * Decide si la SESION_ACTIVA persistida pertenece al arranque actual del sistema.
 *
 * Por qué existe: SESION_ACTIVA vive en SharedPreferences, así que sobrevivía a los
 * reinicios de la radio. Al encender el coche, MainActivity encontraba sesión "activa"
 * y saltaba directo a HomeActivity sin mostrar nunca el selector de perfil (regresión
 * de campo 2026-07-05). La sesión debe durar lo que dura el arranque: al apagar y
 * encender la radio, el selector (con su cuenta atrás de auto-launch) vuelve a aparecer.
 *
 * Cómo: /proc/sys/kernel/random/boot_id es un UUID que el kernel regenera en cada
 * arranque. Se guarda junto a la sesión (Prefs.Key.SESION_BOOT_ID) y se compara al
 * restaurar. Sin permisos especiales y disponible en Android 9 / AC8257.
 */
object BootSessionPolicy {

    private const val BOOT_ID_PATH = "/proc/sys/kernel/random/boot_id"

    /**
     * ¿La sesión guardada con [storedBootId] pertenece al arranque [currentBootId]?
     *
     * - Sin boot id actual (ROM sin /proc legible): no podemos distinguir arranques →
     *   se respeta la sesión persistida (comportamiento histórico, sin regresión).
     * - Sin boot id guardado: la sesión es de antes del tracking o de otro arranque →
     *   inválida, se vuelve al selector de perfil.
     */
    fun esMismoArranque(storedBootId: String?, currentBootId: String?): Boolean = when {
        currentBootId.isNullOrBlank() -> true
        storedBootId.isNullOrBlank() -> false
        else -> storedBootId == currentBootId
    }

    /** Boot id del arranque actual, o null si la ROM no expone /proc/sys/kernel/random/boot_id. */
    fun leerBootIdActual(): String? = runCatching {
        File(BOOT_ID_PATH).readText().trim().ifEmpty { null }
    }.getOrNull()
}
