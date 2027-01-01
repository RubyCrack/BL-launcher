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
import androidx.annotation.MainThread
import com.ruben.launcherruby.R
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import com.ruben.launcherruby.core.storage.FileUtils
import com.ruben.launcherruby.ui.common.image.ImageDecode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference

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

    private data class Sources(val profile: String, val prepared: String?, val original: String?)
    private data class SourceFile(val path: String, val prepared: Boolean, val modified: Long, val size: Long)
    private data class WallpaperCache(val sources: Sources, val files: List<SourceFile>, val bitmap: Bitmap?)
    private data class LoadedWallpaper(val files: List<SourceFile>, val bitmap: Bitmap?, val owned: Boolean)
    private class Request(
        val sources: Sources,
        val cacheGeneration: Long,
        val job: Job,
        val alive: () -> Boolean,
        val onFallbackRendered: () -> Unit
    )

    // Main owns the cache; displayed bitmaps remain valid in other Activities until the GC releases them.
    @Volatile private var cachedWallpaper: WallpaperCache? = null
    @Volatile private var cacheGeneration = 0L
    private var trimGeneration = 0L

    private fun sources(prefs: ProfilePrefsManager): Sources? {
        val prepared = prefs.getNullableString(Prefs.Key.WALLPAPER_PREPARED_PATH)?.takeIf(String::isNotBlank)
        val original = prefs.getNullableString(Prefs.Key.WALLPAPER_PATH)?.takeIf(String::isNotBlank)
        return if (prepared == null && original == null) null else Sources(prefs.activeProfile, prepared, original)
    }

    /** Uses only preference/cache state; filesystem validation belongs to renderWallpaper's IO work. */
    @MainThread
    fun isWallpaperActive(profilePrefs: ProfilePrefsManager): Boolean {
        val configured = sources(profilePrefs) ?: return false
        val cached = cachedWallpaper?.takeIf { it.sources == configured } ?: return true
        return cached.bitmap?.isRecycled == false
    }

    @MainThread
    internal fun wallpaperKey(profilePrefs: ProfilePrefsManager): String? =
        sources(profilePrefs)?.let { "$it|$cacheGeneration" }

    @MainThread
    fun renderCachedWallpaper(target: ImageView?, profilePrefs: ProfilePrefsManager): Boolean {
        val img = target ?: return false
        val configured = sources(profilePrefs) ?: return false
        val cached = cachedWallpaper?.takeIf { it.sources == configured } ?: return false
        val bitmap = cached.bitmap?.takeUnless(Bitmap::isRecycled) ?: return false
        aplicarWallpaper(img, bitmap)
        return true
    }

    @MainThread
    fun invalidateWallpaperCache() {
        cacheGeneration++
        cachedWallpaper = null
    }

    /** Drops only the cached bitmap reference under memory pressure without recycling displayed views. */
    @MainThread
    fun trimCache() {
        trimGeneration++
        cachedWallpaper = null
    }

    @MainThread
    internal fun cancelWallpaper(img: ImageView) {
        val request = img.getTag(R.id.wallpaper_request) as? Request ?: return
        img.setTag(R.id.wallpaper_request, null)
        request.job.cancel()
    }

    @MainThread
    fun renderWallpaper(
        scope: CoroutineScope,
        target: ImageView?,
        profilePrefs: ProfilePrefsManager,
        onFallbackRendered: () -> Unit = {},
        alive: () -> Boolean
    ) {
        val img = target ?: return
        val configured = sources(profilePrefs)
        val previous = img.getTag(R.id.wallpaper_request) as? Request
        if (previous != null && previous.sources == configured &&
            previous.cacheGeneration == cacheGeneration && previous.job.isActive) return
        cancelWallpaper(img)
        if (configured == null) {
            renderDefault(img, profilePrefs)
            return
        }
        if (!renderCachedWallpaper(img, profilePrefs)) renderDefault(img, profilePrefs)
        val cached = cachedWallpaper?.takeIf { it.sources == configured }
        val requestedCacheGeneration = cacheGeneration
        val requestedTrimGeneration = trimGeneration
        // The view owns the callbacks. A slow decode must not retain the retired dashboard.
        val targetRef = WeakReference(img)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var loaded: LoadedWallpaper? = null
            var published = false
            try {
                withContext(DispatcherProvider.artwork) { loaded = loadWallpaper(configured, cached) }
                val current = targetRef.get() ?: return@launch
                val request = current.getTag(R.id.wallpaper_request) as? Request ?: return@launch
                if (request.job !== coroutineContext[Job] || !request.alive() ||
                    request.cacheGeneration != cacheGeneration || sources(profilePrefs) != configured) return@launch
                val result = checkNotNull(loaded)
                // A trim retires cache writes, but the live view still needs its image.
                if (requestedTrimGeneration == trimGeneration || result.bitmap == null) {
                    cachedWallpaper = WallpaperCache(configured, result.files, result.bitmap)
                }
                published = true
                if (result.bitmap == null) {
                    renderDefault(current, profilePrefs)
                    request.onFallbackRendered()
                } else aplicarWallpaper(current, result.bitmap)
            } finally {
                if (!published && loaded?.owned == true) loaded?.bitmap?.recycle()
                targetRef.get()?.let { current ->
                    val request = current.getTag(R.id.wallpaper_request) as? Request
                    if (request?.job === coroutineContext[Job]) current.setTag(R.id.wallpaper_request, null)
                }
            }
        }
        img.setTag(R.id.wallpaper_request, Request(configured, requestedCacheGeneration, job, alive, onFallbackRendered))
        job.start()
    }

    private fun sourceFile(path: String?, prepared: Boolean): SourceFile? {
        val file = path?.let(::File)?.takeIf(File::isFile) ?: return null
        return SourceFile(file.path, prepared, file.lastModified(), file.length())
    }

    private fun loadWallpaper(configured: Sources, cached: WallpaperCache?): LoadedWallpaper {
        val files = listOfNotNull(
            sourceFile(configured.prepared, true), sourceFile(configured.original, false)
        ).distinctBy(SourceFile::path)
        if (cached != null && cached.files == files && cached.bitmap?.isRecycled != true) {
            return LoadedWallpaper(files, cached.bitmap, owned = false)
        }
        for (file in files) {
            val bitmap = if (file.prepared) decodePrepared(file.path, Bitmap.Config.ARGB_8888)
                else ImageDecode.decodeForDisplay(file.path, MAX_DIM_PX, Bitmap.Config.RGB_565)
            if (bitmap != null) {
                if (sourceFile(file.path, file.prepared) == file) return LoadedWallpaper(files, bitmap, owned = true)
                bitmap.recycle()
            }
        }
        return LoadedWallpaper(files, null, owned = false)
    }

    @MainThread
    private fun renderDefault(img: ImageView, prefs: ProfilePrefsManager) {
        img.scaleType = ImageView.ScaleType.FIT_XY
        ThemeManager.applyTheme(prefs.getString(Prefs.Key.UI_THEME, Prefs.Default.UI_THEME), null, img)
    }

    /** Pinta [bmp] en [img] con CENTER_CROP y el scrim oscuro. SRC_ATOP con negro translúcido
     *  sobre una foto opaca = oscurecido uniforme. */
    @MainThread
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
            val compressed = FileOutputStream(tmp).use { output ->
                val success = bmp.compress(Bitmap.CompressFormat.JPEG, PREPARED_JPEG_QUALITY, output)
                output.fd.sync()
                success
            }
            if (WallpaperGeometry.isEncodedOutputValid(compressed, tmp.length()) &&
                FileUtils.promoteTempFile(tmp, dst) != null) {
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
