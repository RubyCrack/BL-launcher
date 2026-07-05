package com.ruben.launcherruby.features.music.artwork

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF

/**
 * AlbumArtProcessor — escalado y caché de la carátula recibida de MediaMetadata.
 *
 * Extraído de MusicManager (God-manager) como una unidad cohesiva y pura: sin Context,
 * sin sesión, sin estado de radio. Solo recibe un Bitmap + claves de canción y devuelve
 * un Bitmap procesado, cacheado en dos capas (clave por título y por identidad).
 *
 * Thread-safety: no es thread-safe por sí mismo — replica el contrato previo, donde
 * scaleBitmapIfNeeded() se invocaba siempre desde MusicManager bajo publicationLock en
 * Main thread. El caller mantiene esa exclusión; este objeto no añade locks (evita
 * sincronización en hot-path, §10.5).
 *
 * FIX-BITMAP (heredado): de 3 bitmaps intermedios a 1.
 *   Antes (src > MAX_PX): createScaledBitmap (ARGB_8888 ~256KB) + createBitmap (~256KB)
 *   + copy(RGB_565) (~128KB) = 3 bitmaps vivos antes del GC.
 *   Ahora: createBitmap(RGB_565) + Canvas.drawBitmap con FILTER_BITMAP_FLAG = 1 bitmap.
 *
 * REVERT-WEAKREF (heredado): ultimaCaratulaRaw es referencia fuerte. El bitmap de
 * MediaMetadata sigue vivo mientras la sesión esté activa; una WeakReference dejaba al GC
 * limpiar el ancla de identidad (src === raw) justo cuando se necesitaba para comparar,
 * reprocesando de más al cambiar de canción dentro del mismo álbum.
 */
class AlbumArtProcessor {

    private companion object {
        // El widget de carátula (cardAlbum) ocupa ~42% del ancho de pantalla con centerCrop:
        // ~430 px en 1024×600 y ~538 px en 1280×720. A 256 px el ImageView ampliaba ~2× y se
        // veía pixelado en la radio real (mismo efecto que el avatar pixelado: bien en emulador,
        // mal en hardware). 640 px cubre con holgura las resoluciones de head-unit habituales sin
        // upscaling. Coste: 640×640 RGB_565 ≈ 800 KB para 1-2 carátulas cacheadas (asumible).
        const val MAX_CARATULA_PX = 640

        // Paint precalculado una vez — cero allocations en scale().
        // FILTER_BITMAP_FLAG activa el filtro bilineal durante el escalado, equivalente
        // al `filter = true` de createScaledBitmap pero sin la copia intermedia ARGB_8888.
        // Inmutable, sin riesgo de concurrencia.
        val SCALE_PAINT = Paint(Paint.FILTER_BITMAP_FLAG)
    }

    private var ultimaCaratulaRaw: Bitmap? = null
    private var ultimaCaratulaProcesada: Bitmap? = null
    private var ultimaCaratulaGeneration = -1
    private var ultimaCaratulaWidth = -1
    private var ultimaCaratulaHeight = -1

    private var lastMetaTitle: String? = null
    private var lastMetaArtist: String? = null
    private var lastMetaAlbum: String? = null

    /**
     * Devuelve la carátula escalada a MAX_CARATULA_PX en RGB_565, cacheada.
     * Equivalente a la antigua MusicManager.scaleBitmapIfNeeded().
     */
    fun scale(src: Bitmap?, titulo: String, artista: String, album: String): Bitmap? {
        src ?: return null

        // FIX-GC-CHURN: misma canción y carátula ya procesada → salir antes de que Android
        // compruebe el generationId del Bitmap IPC fantasma.
        if (titulo.isNotEmpty() && titulo == lastMetaTitle &&
            artista == lastMetaArtist &&
            album == lastMetaAlbum &&
            ultimaCaratulaProcesada != null
        ) {
            return ultimaCaratulaProcesada
        }

        val max = MAX_CARATULA_PX
        val generation = src.generationId
        // Ancla de identidad: ver REVERT-WEAKREF arriba.
        if (src === ultimaCaratulaRaw &&
            generation == ultimaCaratulaGeneration &&
            src.width == ultimaCaratulaWidth &&
            src.height == ultimaCaratulaHeight
        ) {
            return ultimaCaratulaProcesada
        }

        val processed = if (src.width > max || src.height > max) {
            val ratio = max.toFloat() / maxOf(src.width, src.height)
            val w = (src.width * ratio).toInt().coerceAtLeast(1)
            val h = (src.height * ratio).toInt().coerceAtLeast(1)

            val dst = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565)
            Canvas(dst).drawBitmap(src, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), SCALE_PAINT)
            dst
        } else {
            // Copia defensiva en RGB_565: no devolvemos la referencia original porque
            // el sistema puede reciclar el bitmap de MediaMetadata entre callbacks.
            src.copy(Bitmap.Config.RGB_565, false)
        }

        ultimaCaratulaRaw = src
        ultimaCaratulaProcesada = processed
        ultimaCaratulaGeneration = generation
        ultimaCaratulaWidth = src.width
        ultimaCaratulaHeight = src.height

        lastMetaTitle = titulo
        lastMetaArtist = artista
        lastMetaAlbum = album

        return processed
    }

    /** Limpieza total. Equivale a lo que liberar() hacía sobre la caché de carátula. */
    fun reset() {
        ultimaCaratulaRaw = null
        ultimaCaratulaProcesada = null
        ultimaCaratulaGeneration = -1
        ultimaCaratulaWidth = -1
        ultimaCaratulaHeight = -1
        lastMetaTitle = null
        lastMetaArtist = null
        lastMetaAlbum = null
    }

    /**
     * Invalida solo la clave por título (capa rápida), manteniendo el ancla de identidad.
     * Equivale al reset parcial que conectarSesion() hacía al cambiar de sesión.
     */
    fun invalidateTitleKey() {
        lastMetaTitle = null
        lastMetaArtist = null
        lastMetaAlbum = null
    }
}
