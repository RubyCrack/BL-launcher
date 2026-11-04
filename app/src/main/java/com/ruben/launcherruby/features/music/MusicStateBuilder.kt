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
 * (`ultimoEstadoRadioValido` / `ultimaCaratulaRadioValida`) y la última frecuencia textual.
 * Mismo contrato de hilo que antes: el caller invoca [build] confinado
 * a Main (FIX-THREAD-CONFINEMENT), por lo que este objeto no añade locks.
 *
 * El [RadioMetadataDetector] se comparte con MusicManager (es puro y su caché de
 * `esRadioGenerica` es independiente de `extraerFrecuencia`, que es stateless).
 */
class MusicStateBuilder(private val radioDetector: RadioMetadataDetector) {

    // Continuidad de la emisión de radio entre publicaciones (antes en MusicManager).
    private var ultimoEstadoRadioValido: MusicManager.MusicState? = null
    private var ultimaCaratulaRadioValida: Bitmap? = null

    private var lastFrequencyTitle: String? = null
    private var lastFrequencyArtist: String? = null
    private var lastFrequency: String? = null

    /** Datos resueltos por el caller; el builder no toca Android ni el sistema. */
    data class Inputs(
        val titulo: String,
        val album: String,
        val artistRaw: String?,
        val artista: String,
        val perfil: MusicAppProfile?,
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
        val cancion = if (esRadio) {
            inp.artistRaw?.takeIf { it.contains(" - ") } ?: inp.titulo.takeIf { it.contains(" - ") }
        } else null
        val frecuencia = if (esRadio && cancion == null) frecuenciaRadio(inp.titulo, inp.artista) else null
        val tieneCancionReal = cancion != null
        val esRadioNativaSinCaratula = esRadio && !tieneCancionReal &&
            (frecuencia != null || inp.perfil?.esRadioNativa == true || inp.perfilFallbackEsRadioNativa)

        if (tieneCancionReal) {
            ultimaCaratulaRadioValida = inp.caratulaProcesada
        }

        // Orden conservado: resolverCaratulaFinal lee el ultimoEstadoRadioValido ANTERIOR,
        // antes de que construirEstadoRadio lo actualice.
        val caratula = resolverCaratulaFinal(
            inp.caratulaProcesada, esRadio, tieneCancionReal, esRadioNativaSinCaratula
        )

        val state = if (esRadio) {
            construirEstadoRadio(inp, cancion, frecuencia, esRadioNativaSinCaratula)
        } else {
            construirEstadoMusica(inp)
        }
        return Result(state, caratula)
    }

    /** Limpieza total. Llamar al cambiar de sesión y al liberar. */
    fun reset() {
        ultimoEstadoRadioValido = null
        ultimaCaratulaRadioValida = null
        lastFrequencyTitle = null
        lastFrequencyArtist = null
        lastFrequency = null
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

    private fun frecuenciaRadio(titulo: String, artista: String): String? {
        if (titulo != lastFrequencyTitle || artista != lastFrequencyArtist) {
            lastFrequency = radioDetector.extraerFrecuencia(titulo) ?: radioDetector.extraerFrecuencia(artista)
            lastFrequencyTitle = titulo
            lastFrequencyArtist = artista
        }
        return lastFrequency
    }

    private fun construirEstadoRadio(
        inp: Inputs,
        cancion: String?,
        frecuenciaTextual: String?,
        esRadioNativaSinCaratula: Boolean
    ): MusicManager.MusicState {
        val radioUsesSkip = inp.perfil?.usaSkipParaEmisora == true ||
            inp.perfil?.esRadioNativa == true ||
            inp.perfilFallbackEsRadioNativa
        if (esRadioNativaSinCaratula) {
            val frecuencia = inp.nativeRadioFrequency.ifBlank {
                frecuenciaTextual.orEmpty()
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

        return if (cancion != null) {
            MusicManager.MusicState(
                titulo = cancion.substringAfter(" - ").trim(),
                artista = cancion.substringBefore(" - ").trim(),
                reproduciendo = inp.reproduciendo,
                paqueteApp = inp.paqueteVisual,
                appName = inp.appName,
                esCaratulaParaPalette = true,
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

    private fun construirEstadoMusica(inp: Inputs): MusicManager.MusicState =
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
            esCaratulaParaPalette = true,
            shuffleOn = inp.shuffleOn,
            repeatMode = inp.repeatMode,
            soportaShuffle = inp.soportaShuffle,
            soportaRepeat = inp.soportaRepeat,
            soportaSeek = inp.soportaSeek && inp.duracionRaw > 0L && inp.perfil?.ignorarDuracion != true,
            playbackStatus = inp.playbackStatus,
            metadataOrigin = inp.metadataOrigin
        )
}
