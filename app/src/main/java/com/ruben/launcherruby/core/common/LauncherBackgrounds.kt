package com.ruben.launcherruby.core.common

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.BitmapDrawable
import android.view.Window
import android.widget.ImageView
import com.ruben.launcherruby.core.events.DispatcherProvider
import com.ruben.launcherruby.core.prefs.Prefs
import com.ruben.launcherruby.core.prefs.ProfilePrefsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Render del wallpaper y el splash personalizados del perfil activo.
 *
 * Cierra un hueco real: `WALLPAPER_PATH`/`SPLASH_PATH` se guardaban (y el wallpaper se fijaba como
 * fondo del SISTEMA vía WallpaperManager), pero NADA los dibujaba dentro del launcher —su fondo
 * opaco (`backgroundGradient`) tapaba el wallpaper del sistema, y el splash no se leía nunca. El
 * HOME del OEM sí redibuja su propio fondo (`Page_PopWallpaper` → `updateMainBackground` →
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

    // Caché de proceso del wallpaper ya decodificado (1 entrada: el del perfil activo). Antes
    // [renderWallpaper] re-decodificaba de eMMC en CADA onResume → tirón visible en disco lento.
    // La clave es path + lastModified: el wallpaper se guarda SIEMPRE con el mismo nombre
    // (wallpaper_custom.jpg), así que cambiarlo conserva el path → sin el timestamp mostraríamos
    // la imagen vieja. Solo se accede desde el hilo principal (los callers usan lifecycleScope =
    // Main); @Volatile por visibilidad. No reciclamos el bitmap anterior a propósito: el mismo
    // bitmap puede estar pintándose en otra Activity (Home/Main) y el GC ya libera el nativo
    // cuando deja de referenciarse; reciclarlo arriesgaría un "trying to use a recycled bitmap".
    private data class WallpaperCache(val clave: String, val bitmap: Bitmap)
    @Volatile private var cachedWallpaper: WallpaperCache? = null

    /** Clave de caché que invalida al reemplazar el archivo (mismo path, distinto timestamp). */
    private fun claveCache(path: String): String = "$path|${File(path).lastModified()}"

    private fun wallpaperPath(profilePrefs: ProfilePrefsManager): String? =
        profilePrefs.getNullableString(Prefs.Key.WALLPAPER_PATH)
            ?.takeIf { it.isNotBlank() && File(it).exists() }

    /** ¿Hay wallpaper personalizado activo? Síncrono — para decidir si saltar el tint de tema. */
    fun isWallpaperActive(profilePrefs: ProfilePrefsManager): Boolean =
        wallpaperPath(profilePrefs) != null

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
        val path = wallpaperPath(profilePrefs)
        if (path == null) {
            img.setImageResource(defaultRes)
            img.clearColorFilter()
            return
        }
        // Camino rápido síncrono: si ya tenemos este wallpaper decodificado (mismo path y
        // timestamp), lo pintamos sin decodificar ni lanzar corrutina (cero IO de imagen).
        val clave = claveCache(path)
        cachedWallpaper?.let { cache ->
            if (cache.clave == clave && !cache.bitmap.isRecycled) {
                aplicarWallpaper(img, cache.bitmap)
                return
            }
        }
        scope.launch {
            val bmp = withContext(DispatcherProvider.io) { decodeSampled(path) }
            if (bmp == null) {
                img.setImageResource(defaultRes)
                return@launch
            }
            // Cacheamos aunque la vista haya muerto: el bitmap sirve para el próximo render
            // (otra Activity viva lo reusará por el camino rápido).
            cachedWallpaper = WallpaperCache(clave, bmp)
            if (alive()) aplicarWallpaper(img, bmp)
        }
    }

    /** Pinta [bmp] en [img] con CENTER_CROP y el scrim oscuro. SRC_ATOP con negro translúcido
     *  sobre una foto opaca = oscurecido uniforme. */
    private fun aplicarWallpaper(img: ImageView, bmp: Bitmap) {
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        img.setImageBitmap(bmp)
        img.setColorFilter(Color.argb(WALLPAPER_SCRIM_ALPHA, 0, 0, 0), PorterDuff.Mode.SRC_ATOP)
    }

    /**
     * Fija el splash personalizado como fondo de ventana durante el arranque de la Activity.
     * Solo decodifica si el usuario configuró un splash (opt-in) → coste cero por defecto. Llamar
     * pronto en onCreate (tras setTheme), antes de inflar el contenido.
     */
    fun applyCustomSplash(context: Context, window: Window, profilePrefs: ProfilePrefsManager) {
        val path = profilePrefs.getNullableString(Prefs.Key.SPLASH_PATH)
            ?.takeIf { it.isNotBlank() && File(it).exists() } ?: return
        val bmp = decodeSampled(path) ?: return
        window.setBackgroundDrawable(BitmapDrawable(context.resources, bmp))
    }

    private fun decodeSampled(path: String): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply {
            inSampleSize = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / MAX_DIM_PX)
            inPreferredConfig = Bitmap.Config.RGB_565
        })
    }.getOrNull()
}
