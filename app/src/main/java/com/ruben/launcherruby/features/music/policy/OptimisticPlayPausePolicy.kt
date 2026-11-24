package com.ruben.launcherruby.features.music.policy

/**
 * Feedback optimista del botón play/pause de la music card.
 *
 * En el AC8257 el toggle tarda un round-trip Binder (MediaSession/OEM) en confirmarse;
 * hasta entonces el icono no cambiaba y el usuario re-tocaba (motivo del throttle de acciones).
 * Esta política registra la expectativa del toque y la muestra durante una ventana
 * acotada: si la sesión confirma, se limpia; si vence sin confirmación, se revierte en
 * silencio al estado real. Nunca miente más de [WINDOW_MS].
 *
 * Se alimenta con el estado MOSTRADO (no el real) en [onToggleRequested]: así un doble
 * toque cancela la expectativa pendiente de forma natural (la nueva expectativa coincide
 * con el real → confirmación instantánea).
 *
 * Sin dependencias de Android; reloj inyectado (SystemClock.elapsedRealtime en producción).
 * No es thread-safe: MusicManager la usa siempre bajo publicationLock.
 */
class OptimisticPlayPausePolicy {

    private var expectedPlaying: Boolean? = null
    private var deadlineMs = 0L

    fun onToggleRequested(displayedPlaying: Boolean, nowMs: Long) {
        expectedPlaying = !displayedPlaying
        deadlineMs = nowMs + WINDOW_MS
    }

    fun resolveDisplayedPlaying(realPlaying: Boolean, nowMs: Long): Boolean {
        val expected = expectedPlaying ?: return realPlaying
        if (realPlaying == expected || nowMs >= deadlineMs) {
            // Confirmado por la sesión, o rollback silencioso al vencer la ventana.
            reset()
            return realPlaying
        }
        return expected
    }

    fun reset() {
        expectedPlaying = null
        deadlineMs = 0L
    }

    companion object {
        const val WINDOW_MS = 1_500L
    }
}
