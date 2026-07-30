package com.ruben.launcherruby.features.music

import android.graphics.Bitmap
import com.ruben.launcherruby.features.music.policy.MetadataOrigin
import com.ruben.launcherruby.features.music.policy.PlaybackStatus

/**
 * MusicStateBuilder — combina los datos ya resueltos de una sesión en el [MusicManager.MusicState]
 * final y decide qué carátula publicar.
 *
 * NÚCLEO PURO: sin Context, sin MediaController, sin acceso a sistema. Toda dependencia de
 * Android/OEM (nombre de app, paquete visual, acciones de shuffle/repeat, escalado de carátula,
 * duración/posición) la resuelve el caller (MusicManager) y la pasa ya hecha en [Inputs].
 *
 * Extraído de MusicManager (God-manager) para aislar la lógica que históricamente ha dado bugs:
 * etiquetado radio vs música, "canción real" en RDS y continuidad de carátula de radio.
 *
 * ESTADO: mantiene la continuidad de la emisión de radio entre publicaciones
 * (`ultimoEstadoRadioValido` / `ultimaCaratulaRadioValida`) y la caché de la última evaluación de
 * `esRadioNativaSinCaratula`. Mismo contrato de hilo que antes: el caller invoca [build] confinado
 * a Main (FIX-THREAD-CONFINEMENT), por lo que este objeto no añade locks.
 *
 * El [RadioMetadataDetector] se comparte con MusicManager (es puro y su caché de
 * `esRadioGenerica` es independiente de `extraerFrecuencia`, que es stateless).
 */
class MusicStateBuilder(private val radioDetector: RadioMetadataDetector) {

    // Continuidad de la emisión de radio entre publicaciones (antes en MusicManager).
    private var ultimoEstadoRadioValido: MusicManager.MusicState? = null
    private var ultimaCaratulaRadioValida: Bitmap? = null

    // Caché de la última evaluación de esRadioNativaSinCaratula.
    private var lastRegexTitle: String? = null
    private var lastRegexArtist: String? = null
    private var lastRegexResult: Boolean = false

    /** Datos resueltos por el caller; el builder no toca Android ni el sistema. */
    data class Inputs(
        val titulo: String,
        val album: String,
        val artistRaw: String?,
        val artista: String,
        val perfil: MusicManager.AppProfile?,
        val packageName: String,
        val reproduciendo: Boolean,
        val caratulaProcesada: Bitmap?,
        /** Nombre a mostrar, ya resuelto (MusicManager.nombreFuente). */
        val appName: String,
        /** Paquete que debe ver la UI, ya resuelto (MusicManager.paqueteVisualParaSesion). */
        val paqueteVisual: String,
        /** Duración cruda de la metadata; el builder aplica perfil.ignorarDuracion. */
        val duracionRaw: Long,
        val posicion: Long,
        val playbackSpeed: Float,
        val positionUpdatedAtMs: Long,
        /** perfilPara(packageName)?.esRadioNativa == true, resuelto por el caller. */
        val perfilFallbackEsRadioNativa: Boolean,
        /** Nombre RDS y frecuencia leídos directamente de IRadio para la fuente OEM nativa. */
        val nativeRadioStationName: String,
        val nativeRadioFrequency: String,
        val nativeRadioSeeking: Boolean,
        val playbackStatus: PlaybackStatus,
        val metadataOrigin: MetadataOrigin,
        val shuffleOn: Boolean,
        val repeatMode: Int,
        val soportaShuffle: Boolean,
        val soportaRepeat: Boolean,
        val soportaSeek: Boolean
    )

    /** Estado + carátula resueltos. El caller los publica en sus StateFlow. */
    data class Result(
        val state: MusicManager.MusicState,
        val caratula: Bitmap?
    )

    fun build(inp: Inputs): Result {
        val esRadio = inp.perfil?.esRadio == true
        val tieneCancionReal = esRadio && inp.artista.contains(" - ")
        val esRadioNativaSinCaratula =
            esRadioNativaSinCaratula(inp.titulo, inp.artista, inp.perfil, inp.perfilFallbackEsRadioNativa)

        if (tieneCancionReal) {
            ultimaCaratulaRadioValida = inp.caratulaProcesada
        }

        // Orden conservado: resolverCaratulaFinal lee el ultimoEstadoRadioValido ANTERIOR,
        // antes de que construirEstadoRadio lo actualice.
        val caratula = resolverCaratulaFinal(
            inp.caratulaProcesada, esRadio, tieneCancionReal, esRadioNativaSinCaratula
        )

        val esGenerica = esCaratulaGenerica(inp.artistRaw, inp.perfil)

        val state = if (inp.perfil != null && inp.perfil.esRadio) {
            construirEstadoRadio(inp, esGenerica, esRadioNativaSinCaratula)
        } else {
            construirEstadoMusica(inp, esGenerica)
        }
        return Result(state, caratula)
    }

    /** Limpieza total. Llamar al cambiar de sesión y al liberar. */
    fun reset() {
        ultimoEstadoRadioValido = null
        ultimaCaratulaRadioValida = null
        lastRegexTitle = null
        lastRegexArtist = null
        lastRegexResult = false
    }

    private fun resolverCaratulaFinal(
        caratulaProcesada: Bitmap?,
        esRadio: Boolean,
        tieneCancionReal: Boolean,
        esRadioNativaSinCaratula: Boolean
    ): Bitmap? = when {
        esRadioNativaSinCaratula -> null
        esRadio && !tieneCancionReal && ultimoEstadoRadioValido != null ->
            ultimaCaratulaRadioValida ?: caratulaProcesada
        else -> caratulaProcesada
    }

    private fun esRadioNativaSinCaratula(
        titulo: String,
        artista: String,
        perfil: MusicManager.AppProfile?,
        perfilFallbackEsRadioNativa: Boolean
    ): Boolean {
        if (perfil?.esRadio != true) return false

        if (titulo == lastRegexTitle && artista == lastRegexArtist) {
            return lastRegexResult
        }

        val tieneCancionReal = artista.contains(" - ") || titulo.contains(" - ")
        val result = if (tieneCancionReal) {
            false
        } else {
            val tieneFrecuencia = radioDetector.extraerFrecuencia(titulo) != null ||
                radioDetector.extraerFrecuencia(artista) != null
            tieneFrecuencia || perfil.esRadioNativa || perfilFallbackEsRadioNativa
        }

        lastRegexTitle = titulo
        lastRegexArtist = artista
        lastRegexResult = result
        return result
    }

    private fun esCaratulaGenerica(artistRaw: String?, perfil: MusicManager.AppProfile?): Boolean {
        if (perfil?.esRadio != true) return false
        return !(artistRaw ?: "").contains(" - ")
    }

    private fun construirEstadoRadio(
        inp: Inputs,
        esGenerica: Boolean,
        esRadioNativaSinCaratula: Boolean
    ): MusicManager.MusicState {
        val radioUsesSkip = inp.perfil?.usaSkipParaEmisora == true ||
            inp.perfil?.esRadioNativa == true ||
            inp.perfilFallbackEsRadioNativa
        if (esRadioNativaSinCaratula) {
            val frecuencia = inp.nativeRadioFrequency.ifBlank {
                radioDetector.extraerFrecuencia(inp.titulo)
                    ?: radioDetector.extraerFrecuencia(inp.artista)
                    ?: ""
            }
            val emisora = inp.nativeRadioStationName.trim()
            val textoPrincipal = emisora.ifBlank {
                frecuencia.ifBlank { "Radio FM" }
            }
            return MusicManager.MusicState(
                titulo = textoPrincipal,
                artista = if (emisora.isNotBlank()) frecuencia else "",
                reproduciendo = inp.reproduciendo,
                paqueteApp = inp.paqueteVisual,
                appName = inp.appName,
                esCaratulaParaPalette = false,
                esRadio = true,
                radioUsesSkip = radioUsesSkip,
                esRadioNativaSinCaratula = true,
                frecuenciaRadio = frecuencia,
                radioSeeking = inp.nativeRadioSeeking,
                playbackStatus = inp.playbackStatus,
                metadataOrigin = inp.metadataOrigin
            )
        }

        val tieneCancionReal = inp.artista.contains(" - ")
        return if (tieneCancionReal) {
            MusicManager.MusicState(
                titulo = inp.artista.substringAfter(" - ").trim(),
                artista = inp.artista.substringBefore(" - ").trim(),
                reproduciendo = inp.reproduciendo,
                paqueteApp = inp.paqueteVisual,
                appName = inp.appName,
                esCaratulaParaPalette = !esGenerica,
                esRadio = true,
                radioUsesSkip = radioUsesSkip,
                playbackStatus = inp.playbackStatus,
                metadataOrigin = inp.metadataOrigin
            ).also { ultimoEstadoRadioValido = it }
        } else {
            ultimoEstadoRadioValido?.copy(
                reproduciendo = inp.reproduciendo,
                playbackStatus = inp.playbackStatus,
                metadataOrigin = inp.metadataOrigin
            )
                ?: MusicManager.MusicState(
                    titulo = inp.perfil?.nombreMostrable ?: "",
                    reproduciendo = inp.reproduciendo,
                    paqueteApp = inp.paqueteVisual,
                    appName = inp.appName,
                    esCaratulaParaPalette = false,
                    esRadio = true,
                    radioUsesSkip = radioUsesSkip,
                    playbackStatus = inp.playbackStatus,
                    metadataOrigin = inp.metadataOrigin
                )
        }
    }

    private fun construirEstadoMusica(inp: Inputs, esGenerica: Boolean): MusicManager.MusicState =
        MusicManager.MusicState(
            titulo = inp.titulo,
            artista = inp.artista,
            album = inp.album,
            reproduciendo = inp.reproduciendo,
            paqueteApp = inp.paqueteVisual,
            appName = inp.appName,
            duracion = if (inp.perfil?.ignorarDuracion == true) 0L else inp.duracionRaw,
            posicion = inp.posicion,
            playbackSpeed = inp.playbackSpeed,
            positionUpdatedAtMs = inp.positionUpdatedAtMs,
            esCaratulaParaPalette = !esGenerica,
            shuffleOn = inp.shuffleOn,
            repeatMode = inp.repeatMode,
            soportaShuffle = inp.soportaShuffle,
            soportaRepeat = inp.soportaRepeat,
            soportaSeek = inp.soportaSeek,
            playbackStatus = inp.playbackStatus,
            metadataOrigin = inp.metadataOrigin
        )
}
