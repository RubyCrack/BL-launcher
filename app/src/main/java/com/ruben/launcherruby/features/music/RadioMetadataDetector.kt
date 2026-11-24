package com.ruben.launcherruby.features.music

import android.media.MediaMetadata
import android.media.session.PlaybackState

/**
 * RadioMetadataDetector — heurística de detección de radio a partir de la metadata
 * de MediaSession.
 *
 * Extraído de MusicManager (God-manager) como unidad cohesiva: parseo de frecuencia FM
 * y decisión "esto es una radio genérica" + su caché. No toca Context, sesión, carátula
 * ni estado de perfiles — solo lee MediaMetadata/PlaybackState y devuelve booleanos/strings.
 *
 * Thread-safety: replica el contrato previo. esRadioGenerica() se invocaba desde
 * MusicManager bajo el mismo hilo que el resto de la resolución de sesión (Main, tras
 * FIX-SESSION-THREAD). El caller mantiene esa exclusión; este objeto no añade locks.
 */
class RadioMetadataDetector {

    // Caché de la última evaluación de esRadioGenerica (evita re-evaluar regex/contains
    // en cada emisión de estado cuando la metadata no ha cambiado).
    private var lastGenericaTitle: String? = null
    private var lastGenericaArtist: String? = null
    private var lastGenericaDuration: Long = -1L
    private var lastGenericaState: Int = -1
    private var lastGenericaResult: Boolean = false

    private val regexFrecuencia = Regex(
        """\b(\d{2,3}[.,]\d)\s*(FM|AM|MHz|KHz)?\b""",
        RegexOption.IGNORE_CASE
    )

    private val regexFrecuenciaConUnidad = Regex(
        """\b\d{2,3}[.,]\d\s*(FM|AM|MHz|KHz)\b""",
        RegexOption.IGNORE_CASE
    )

    /** Extrae una frecuencia tipo "101.5" del texto, normalizando coma a punto. */
    fun extraerFrecuencia(texto: String): String? =
        regexFrecuencia.find(texto)?.groups?.get(1)?.value?.replace(',', '.')

    /**
     * Heurística: ¿la metadata corresponde a una emisión de radio genérica?
     * Sin duración, en estado playing/buffering, y con título/artista que parece
     * frecuencia con unidad explícita (FM/AM/MHz/KHz) o "Emisora - Canción".
     */
    fun esRadioGenerica(meta: MediaMetadata?, playbackState: PlaybackState?): Boolean {
        val duracion = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: -1L
        if (duracion > 0L) return false

        val estado = playbackState?.state ?: return false
        if (estado != PlaybackState.STATE_PLAYING &&
            estado != PlaybackState.STATE_BUFFERING
        ) return false

        val titulo = meta?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: ""
        val artista = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: ""

        if (titulo == lastGenericaTitle && artista == lastGenericaArtist &&
            duracion == lastGenericaDuration && estado == lastGenericaState
        ) {
            return lastGenericaResult
        }

        val result = when {
            regexFrecuenciaConUnidad.containsMatchIn(titulo)       -> true
            artista.contains(" - ") || titulo.contains(" - ")       -> true
            else                                                     -> false
        }

        lastGenericaTitle = titulo
        lastGenericaArtist = artista
        lastGenericaDuration = duracion
        lastGenericaState = estado
        lastGenericaResult = result
        return result
    }

    /** Limpia la caché de evaluación. Llamar al cambiar de sesión y al liberar. */
    fun reset() {
        lastGenericaTitle = null
        lastGenericaArtist = null
        lastGenericaDuration = -1L
        lastGenericaState = -1
        lastGenericaResult = false
    }
}
