package com.ruben.launcherruby.core.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapRegionDecoder
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import android.widget.ImageView
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.ui.common.image.ImageDecode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.WeakHashMap

/** Main-thread request identities; keys must not keep destroyed views alive. */
internal class WallpaperRequestGate {
    private val generations = WeakHashMap<Any, Long>()
    fun begin(target: Any): Long = ((generations[target] ?: 0L) + 1L).also {
        generations[target] = it
    }
    fun isCurrent(target: Any, generation: Long): Boolean = generations[target] == generation
}

internal object LauncherBackgroundCachePolicy {
    fun canRender(
        requestedKey: String,
        cachedKey: String,
        cachedBitmapRecycled: Boolean
    ): Boolean = requestedKey == cachedKey && !cachedBitmapRecycled
}

/**
 * Render del wallpaper personalizado del perfil activo.
 *
 * Cierra un hueco real: `WALLPAPER_PATH` se guardaba (y el wallpaper se fijaba como fondo del
 * SISTEMA vía WallpaperManager), pero NADA lo dibujaba dentro del launcher —su fondo opaco
 * (`backgroundGradient`) tapaba el wallpaper del sistema. El HOME del OEM sí redibuja su propio
 * fondo (`Page_PopWallpaper` → `updateMainBackground` →
 * `Page_Main.setBackground(getDrawableFromPath)`); esto replica ese patrón.
 *
 * Wallpaper: se pinta sobre el ImageView `backgroundGradient` con un scrim oscuro para mantener
 * legible el texto del dashboard (decisión de producto: "imagen + scrim").
 */
object LauncherBackgrounds {

    // ~47% negro: oscurece la foto lo justo para que el texto blanco del dashboard siga legible.
    private const val WALLPAPER_SCRIM_ALPHA = 120
    // Pantalla del AC8257 ~1024 px; techo de muestreo para no decodificar fotos enormes en 1 GB RAM.
    private const val MAX_DIM_PX = 1280
    // Cap del framebuffer para la copia preparada (Fase 1.2). Landscape: ancho ≤1280, alto ≤720.
    private const val MAX_DIM_W = 1280
    private const val MAX_DIM_H = 720
    // JPEG alto para fuente fotográfica; el bitmap de presentación se decodifica como ARGB_8888.
    private const val PREPARED_JPEG_QUALITY = 92

    // Caché de proceso del wallpaper ya decodificado (1 entrada: el del perfil activo). Antes
    // [renderWallpaper] re-decodificaba de eMMC en CADA onResume → tirón visible en disco lento.
    // La clave es path + lastModified: el wallpaper se guarda SIEMPRE con el mismo nombre
    // (wallpaper_custom.jpg), así que cambiarlo conserva el path → sin el timestamp mostraríamos
    // la imagen vieja. Solo se accede desde el hilo principal (los callers usan lifecycleScope =
    // Main); @Volatile por visibilidad. No reciclamos el bitmap anterior a propósito: el mismo
    // bitmap puede estar pintándose en otra Activity (Home/Main) y el GC ya libera el nativo
    // cuando deja de referenciarse; reciclarlo arriesgaría un "trying to use a recycled bitmap".
    private data class WallpaperCache(
        val clave: String,
        val path: String,
        val bitmap: Bitmap
    )
    @Volatile private var cachedWallpaper: WallpaperCache? = null
    private val wallpaperRequests = WallpaperRequestGate()

    /** Clave de caché que invalida al reemplazar el archivo (mismo path, distinto timestamp). */
    private fun claveCache(path: String): String = "$path|${File(path).lastModified()}"

    /** Ruta de presentación y si es la copia preparada (ARGB_8888) o el original (legacy RGB_565). */
    private data class ResolvedBg(val path: String, val prepared: Boolean)

    private fun existingPath(profilePrefs: ProfilePrefsManager, key: String): String? =
        profilePrefs.getNullableString(key)?.takeIf { it.isNotBlank() && File(it).exists() }

    private fun wallpaperPath(profilePrefs: ProfilePrefsManager): String? =
        existingPath(profilePrefs, Prefs.Key.WALLPAPER_PATH)

    private fun configuredWallpaperPath(profilePrefs: ProfilePrefsManager): String? =
        profilePrefs.getNullableString(Prefs.Key.WALLPAPER_PREPARED_PATH)
            ?.takeIf(String::isNotBlank)
            ?: profilePrefs.getNullableString(Prefs.Key.WALLPAPER_PATH)
                ?.takeIf(String::isNotBlank)

    /**
     * Resuelve el fondo a pintar: prefiere la copia preparada al framebuffer; si no existe (wallpaper
     * antiguo aún sin migrar, o preparación fallida), cae al original con decode legacy.
     */
    private fun resolveWallpaper(profilePrefs: ProfilePrefsManager): ResolvedBg? {
        existingPath(profilePrefs, Prefs.Key.WALLPAPER_PREPARED_PATH)?.let { return ResolvedBg(it, true) }
        return wallpaperPath(profilePrefs)?.let { ResolvedBg(it, false) }
    }

    /** ¿Hay wallpaper personalizado activo? Síncrono — para decidir si saltar el tint de tema. */
    fun isWallpaperActive(profilePrefs: ProfilePrefsManager): Boolean =
        wallpaperPath(profilePrefs) != null

    internal fun wallpaperKey(profilePrefs: ProfilePrefsManager): String? =
        resolveWallpaper(profilePrefs)?.let { claveCache(it.path) }

    /**
     * Applies only a live process-cache hit. This is safe in the first-frame
     * shell because it never decodes an image or launches asynchronous work.
     */
    fun renderCachedWallpaper(
        target: ImageView?,
        profilePrefs: ProfilePrefsManager
    ): Boolean {
        val img = target ?: return false
        val requestedPath = configuredWallpaperPath(profilePrefs) ?: return false
        val cache = cachedWallpaper ?: return false
        if (
            !LauncherBackgroundCachePolicy.canRender(
                requestedKey = requestedPath,
                cachedKey = cache.path,
                cachedBitmapRecycled = cache.bitmap.isRecycled
            )
        ) {
            return false
        }
        aplicarWallpaper(img, cache.bitmap)
        return true
    }

    fun invalidateWallpaperCache() {
        cachedWallpaper = null
    }

    /**
     * Pinta el wallpaper (con scrim) sobre [target], o restaura [defaultRes] si no hay wallpaper.
     *
     * Contrato de orden con el tint de tema: el caller debe llamar a este método ANTES de
     * `ThemeManager.applyTheme`, y pasar `filterImg = null` para [target] cuando
     * [isWallpaperActive] es true. El caso "sin wallpaper" es síncrono y limpia el color filter
     * para que el tint de tema vuelva a mandar sobre el degradado por defecto.
     */
    fun renderWallpaper(
        scope: CoroutineScope,
        target: ImageView?,
        profilePrefs: ProfilePrefsManager,
        defaultRes: Int,
        alive: () -> Boolean
    ) {
        val img = target ?: return
        // Even a synchronous default/cache render invalidates an older decode for this view.
        val generation = wallpaperRequests.begin(img)
        val resolved = resolveWallpaper(profilePrefs)
        if (resolved == null) {
            img.setImageResource(defaultRes)
            img.clearColorFilter()
            return
        }
        val path = resolved.path
        val clave = claveCache(path)
        cachedWallpaper?.let { cache ->
            if (
                LauncherBackgroundCachePolicy.canRender(
                    requestedKey = clave,
                    cachedKey = cache.clave,
                    cachedBitmapRecycled = cache.bitmap.isRecycled
                )
            ) {
                aplicarWallpaper(img, cache.bitmap)
                return
            }
        }
        scope.launch {
            // Preparado: ya está al tamaño del framebuffer → decode ARGB_8888 directo (sin banding).
            // Legacy: decode muestreado RGB_565 como antes.
            val bmp = withContext(DispatcherProvider.io) {
                if (resolved.prepared) decodePrepared(path, Bitmap.Config.ARGB_8888) else decodeSampled(path)
            }
            val current = wallpaperRequests.isCurrent(img, generation) && alive() &&
                resolveWallpaper(profilePrefs)?.let { claveCache(it.path) } == clave
            if (!current) {
                bmp?.recycle()
                return@launch
            }
            if (bmp == null) {
                img.setImageResource(defaultRes)
                return@launch
            }
            cachedWallpaper = WallpaperCache(clave, path, bmp)
            aplicarWallpaper(img, bmp)
        }
    }

    /** Pinta [bmp] en [img] con CENTER_CROP y el scrim oscuro. SRC_ATOP con negro translúcido
     *  sobre una foto opaca = oscurecido uniforme. */
    private fun aplicarWallpaper(img: ImageView, bmp: Bitmap) {
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        img.setImageBitmap(bmp)
        img.setColorFilter(Color.argb(WALLPAPER_SCRIM_ALPHA, 0, 0, 0), PorterDuff.Mode.SRC_ATOP)
    }

    /** Copia preparada: ya cabe en el framebuffer → decode sin muestrear en la config indicada. */
    private fun decodePrepared(path: String, config: Bitmap.Config): Bitmap? = runCatching {
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
            inPreferredConfig = config
        })
    }.getOrNull()

    private fun decodeSampled(path: String): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
            inSampleSize = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / MAX_DIM_PX)
            inPreferredConfig = Bitmap.Config.RGB_565
        })
    }.getOrNull()

    /**
     * Prepara una copia de [srcPath] ajustada al framebuffer (center-crop al aspect de pantalla,
     * cap 1280x720, ARGB_8888, SIN upscaling) y la guarda como JPEG en `filesDir`. Devuelve la ruta
     * preparada o null si falla (el caller debe conservar el original). Pesado: llamar SOLO al
     * seleccionar, en IO. Escribe a `.tmp` y renombra para no dejar un archivo a medias.
     */
    @Suppress("DEPRECATION") // Region decoder overload available on Android 9.
    fun prepareForFramebuffer(context: Context, srcPath: String): String? {
        val (targetW, targetH) = framebufferTarget(context)

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(srcPath, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val swap = ImageDecode.orientacionIntercambiaDimensiones(srcPath)
        val rawTargetW = if (swap) targetH else targetW
        val rawTargetH = if (swap) targetW else targetH
        val crop = WallpaperGeometry.plan(bounds.outWidth, bounds.outHeight, rawTargetW, rawTargetH)
        val sample = Integer.highestOneBit(maxOf(1, minOf(crop.srcWidth / rawTargetW, crop.srcHeight / rawTargetH)))
        val decoded = runCatching {
            // Crop before decoding: panoramic originals must not become panoramic bitmaps.
            val decoder = BitmapRegionDecoder.newInstance(srcPath, false)
            try {
                decoder?.decodeRegion(
                    Rect(crop.srcLeft, crop.srcTop, crop.srcLeft + crop.srcWidth, crop.srcTop + crop.srcHeight),
                    BitmapFactory.Options().apply {
                        inSampleSize = sample
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                )
            } finally { decoder?.recycle() }
        }.getOrNull() ?: runCatching {
            // Some formats cannot decode regions; their fallback still has a finite pixel budget.
            BitmapFactory.decodeFile(srcPath, BitmapFactory.Options().apply {
                inSampleSize = maxOf(sample, WallpaperGeometry.sampleForPixelBudget(bounds.outWidth, bounds.outHeight))
                inPreferredConfig = Bitmap.Config.ARGB_8888
            })
        }.getOrNull() ?: return null
        // aplicarOrientacionExif recicla `decoded` por dentro si rota → solo se recicla `oriented`.
        val oriented = ImageDecode.aplicarOrientacionExif(srcPath, decoded) ?: return null

        // finally garantiza reciclar oriented y out aunque falle Canvas, compress o el rename.
        val base = File(srcPath).nameWithoutExtension
        val tmp = File(context.filesDir, "${base}_fb.tmp")
        val dst = File(context.filesDir, "${base}_fb.jpg")
        var out: Bitmap? = null
        return try {
            val plan = WallpaperGeometry.plan(oriented.width, oriented.height, targetW, targetH)
            val bmp = Bitmap.createBitmap(plan.outWidth, plan.outHeight, Bitmap.Config.ARGB_8888)
            out = bmp
            Canvas(bmp).drawBitmap(
                oriented,
                Rect(plan.srcLeft, plan.srcTop, plan.srcLeft + plan.srcWidth, plan.srcTop + plan.srcHeight),
                Rect(0, 0, plan.outWidth, plan.outHeight),
                Paint(Paint.FILTER_BITMAP_FLAG)
            )
            val compressed = FileOutputStream(tmp).use {
                bmp.compress(Bitmap.CompressFormat.JPEG, PREPARED_JPEG_QUALITY, it)
            }
            if (WallpaperGeometry.isEncodedOutputValid(compressed, tmp.length()) && tmp.renameTo(dst)) {
                dst.absolutePath
            } else {
                if (!tmp.delete() && tmp.exists()) {
                    android.util.Log.w("LauncherBackgrounds", "No se pudo borrar el temporal: ${tmp.name}")
                }
                null
            }
        } catch (oom: OutOfMemoryError) {
            // createBitmap/compress pueden lanzar OOM en la radio de 1 GB. Degradar sin construir
            // mensajes grandes en la ruta OOM: borrar temporal y caer al original (spec Fase 1.2).
            runCatching { tmp.delete() }
            null
        } catch (e: Exception) {
            android.util.Log.e("LauncherBackgrounds", "prepareForFramebuffer falló: ${e.javaClass.simpleName}: ${e.message}")
            runCatching { tmp.delete() }
            null
        } finally {
            oriented.recycle()
            out?.recycle()
        }
    }

    /** Objetivo en landscape, acotado al cap del framebuffer (1280x720) para esta radio. */
    private fun framebufferTarget(context: Context): Pair<Int, Int> {
        val dm = context.resources.displayMetrics
        val w = maxOf(dm.widthPixels, dm.heightPixels).coerceIn(1, MAX_DIM_W)
        val h = minOf(dm.widthPixels, dm.heightPixels).coerceIn(1, MAX_DIM_H)
        return w to h
    }
}
