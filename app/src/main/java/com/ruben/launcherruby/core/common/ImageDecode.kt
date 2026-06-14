package com.ruben.launcherruby.core.common

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.widget.ImageView

/**
 * Decodificación de fotos locales (perfiles) dimensionada al tamaño REAL de pantalla.
 *
 * Por qué existe: las fotos de perfil se veían pixeladas en la radio real pero bien en el
 * emulador. La causa era decodificar a un objetivo fijo en px (256/200) ignorando la
 * densidad de pantalla: un avatar de 180dp ocupa 180 px a densidad 1.0 (emulador típico)
 * pero 360 px a densidad 2.0 (radio real) → la imagen de 256 px se ampliaba y pixelaba.
 * Además se usaba RGB_565, que bandea los degradados de piel.
 *
 * Aquí decodificamos al tamaño en px que la vista va a mostrar de verdad, con un
 * inSampleSize que NUNCA cae por debajo de ese tamaño (sin upscaling = sin pixelado),
 * y en ARGB_8888. Son 1-2 avatares cacheados, así que el coste de RAM es despreciable.
 */
object ImageDecode {

    /**
     * Decodifica [path] para mostrarse a [reqPx] px en su lado mayor. Devuelve null si el
     * archivo no es una imagen válida o [reqPx] no es positivo.
     */
    fun decodeForDisplay(path: String, reqPx: Int): Bitmap? {
        if (reqPx <= 0) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val opts = BitmapFactory.Options().apply {
            inSampleSize = calcularInSampleSize(bounds.outWidth, bounds.outHeight, reqPx)
            inPreferredConfig = Bitmap.Config.ARGB_8888
            // inSampleSize ya fija el tamaño; no queremos el reescalado por densidad de decodeFile.
            inScaled = false
        }
        return BitmapFactory.decodeFile(path, opts)
    }

    /**
     * Mayor potencia de 2 tal que el lado mayor decodificado siga siendo >= [reqPx].
     * Mantener el resultado por encima del tamaño mostrado evita el upscaling que pixela.
     */
    internal fun calcularInSampleSize(width: Int, height: Int, reqPx: Int): Int {
        val maxDim = maxOf(width, height)
        var sample = 1
        while (maxDim / (sample * 2) >= reqPx) sample *= 2
        return sample
    }

    /**
     * Px objetivo para decodificar la foto que va en [view]: su ancho ya medido si lo hay;
     * si no (aún sin layout, o match_parent), el ancho fijado en el layout; y como último
     * recurso [fallbackDp] escalado por densidad. Llamar en el hilo principal.
     */
    fun anchoObjetivo(view: ImageView, fallbackDp: Int): Int {
        // width>0 ya excluye MATCH_PARENT (-1) y WRAP_CONTENT (-2) en layoutParams.
        view.width.takeIf { it > 0 }?.let { return it }
        view.layoutParams?.width?.takeIf { it > 0 }?.let { return it }
        return (fallbackDp * view.resources.displayMetrics.density).toInt()
    }
}
