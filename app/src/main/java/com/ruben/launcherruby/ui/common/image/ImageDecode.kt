package com.ruben.launcherruby.ui.common.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.Size
import android.widget.ImageView
import com.ruben.launcherruby.core.theme.WallpaperGeometry

/**
 * Decodificación de fotos locales dimensionada al tamaño REAL de pantalla, con
 * presupuesto de píxeles, guard de bounds, lectura única de EXIF y captura de OOM.
 */
object ImageDecode {

    private const val DEFAULT_MAX_PIXELS = 1280L * 720 * 4

    fun isValidImage(path: String): Boolean {
        if (path.isBlank()) return false
        val bounds = readBounds(path) ?: return false
        return bounds.outWidth > 0 && bounds.outHeight > 0
    }

    /**
     * Decodifica [path] a [reqPx] en su lado mayor sin exceder [maxPixels]. Para una miniatura
     * [cropSize] permite reducir más si ambos lados siguen cubriendo el recorte CENTER_CROP.
     * Devuelve null si el archivo no es una imagen válida, [reqPx] no es positivo u ocurre OOM.
     */
    fun decodeForDisplay(
        path: String,
        reqPx: Int,
        config: Bitmap.Config = Bitmap.Config.ARGB_8888,
        maxPixels: Long = DEFAULT_MAX_PIXELS,
        cropSize: Size? = null
    ): Bitmap? {
        if (reqPx <= 0 || maxPixels < 4L || path.isBlank()) return null
        val bounds = readBounds(path) ?: return null
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val orientation = readExifOrientation(path)
        val swapped = orientationInterchangesDimensions(orientation)
        val effectiveW = if (swapped) bounds.outHeight else bounds.outWidth
        val effectiveH = if (swapped) bounds.outWidth else bounds.outHeight

        val sample = maxOf(
            calcularInSampleSize(effectiveW, effectiveH, reqPx),
            if (cropSize != null && cropSize.width > 0 && cropSize.height > 0) {
                Integer.highestOneBit(minOf(effectiveW / cropSize.width, effectiveH / cropSize.height))
            } else 1,
            WallpaperGeometry.sampleForPixelBudget(effectiveW, effectiveH, maxPixels)
        )
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = config
            // inSampleSize ya fija el tamaño; no queremos el reescalado por densidad de decodeFile.
            inScaled = false
        }
        val decoded = try {
            BitmapFactory.decodeFile(path, opts)
        } catch (_: OutOfMemoryError) {
            null
        } ?: return null
        return applyExifOrientation(decoded, orientation)
    }

    /**
     * True si la orientación EXIF intercambia ancho/alto (90, 270, transpose, transverse).
     */
    fun orientacionIntercambiaDimensiones(path: String): Boolean =
        orientationInterchangesDimensions(readExifOrientation(path))

    fun aplicarOrientacionExif(path: String, bitmap: Bitmap?): Bitmap? {
        val bmp = bitmap ?: return null
        return applyExifOrientation(bmp, readExifOrientation(path))
    }

    private fun readBounds(path: String): BitmapFactory.Options? = try {
        BitmapFactory.Options().apply { inJustDecodeBounds = true }.also {
            BitmapFactory.decodeFile(path, it)
        }
    } catch (_: Exception) {
        null
    }

    private fun readExifOrientation(path: String): Int = try {
        ExifInterface(path).getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
        )
    } catch (_: Exception) {
        ExifInterface.ORIENTATION_NORMAL
    }

    private fun orientationInterchangesDimensions(orientation: Int): Boolean =
        orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE

    private fun applyExifOrientation(bmp: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90       -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180      -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270      -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL   -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE       -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE      -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
            else -> return bmp // normal/indefinida → sin copia
        }
        return try {
            Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true).also { rotated ->
                if (rotated !== bmp) bmp.recycle()
            }
        } catch (_: OutOfMemoryError) {
            bmp
        }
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
