package com.ruben.launcherruby.hardware.apps

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.DisplayMetrics
import android.util.LruCache

/**
 * Caché de iconos de aplicaciones a nivel de PROCESO.
 *
 * Antes la LruCache vivía dentro de AppsAdapter, que se recrea cada vez que se abre el cajón
     * de apps (y se anula en onDestroy). Resultado: al reabrir el cajón se re-pedía cada icono
 * iconos vía PackageManager (un binder IPC + decode de recurso desde eMMC por icono) → el
 * típico "los iconos aparecen uno a uno". El listado de apps ya se cachea a nivel de proceso
 * en [AppRegistryManager]; esto hace lo mismo con los iconos, así que reabrir es instantáneo.
 *
 * Además carga el icono a DENSIDAD ALTA. `getApplicationIcon(pkg)` devuelve el bucket de
 * densidad que el firmware tenga configurado, y estas HU reportan densidades inconsistentes
 * (la misma causa de las fotos de perfil borrosas) → el icono llegaba submuestreado y se veía
 * blando escalado a 72dp. Pedimos al menos XHIGH para que llegue nítido.
 */
object AppIconCache {

    // 8 MB: sizeOf devuelve KB (ancho*alto*4 bytes ARGB_8888 / 1024). Tope conservador para 1 GB RAM.
    private val cache = object : LruCache<String, Drawable>(8 * 1024) {
        override fun sizeOf(key: String, value: Drawable): Int {
            val w = value.intrinsicWidth.coerceAtLeast(1)
            val h = value.intrinsicHeight.coerceAtLeast(1)
            return (w * h * 4) / 1024
        }
    }
    private val lock = Any()

    /** Icono ya cacheado o null. Síncrono — camino rápido para [onBindViewHolder]. */
    operator fun get(packageName: String): Drawable? = synchronized(lock) { cache[packageName] }

    /**
     * Devuelve el icono de [packageName], cargándolo y cacheándolo si hace falta. Hace IO
     * (PackageManager + recursos de la otra app), así que llamar desde un dispatcher de IO.
     */
    fun load(context: Context, packageName: String): Drawable? {
        get(packageName)?.let { return it }
        val drawable = decodeIcon(context.applicationContext, packageName) ?: return null
        synchronized(lock) { cache.put(packageName, drawable) }
        return drawable
    }

    /** Vaciar bajo presión de memoria (Activity.onTrimMemory). */
    fun trim() = synchronized(lock) { cache.evictAll() }

    private fun decodeIcon(context: Context, packageName: String): Drawable? {
        val pm = context.packageManager
        // Al menos XHIGH para no recibir un icono de un bucket de densidad bajo mal configurado.
        val targetDensity = maxOf(context.resources.displayMetrics.densityDpi, DisplayMetrics.DENSITY_XHIGH)
        return runCatching {
            val appInfo = pm.getApplicationInfo(packageName, 0)
            val iconRes = appInfo.icon
            if (iconRes != 0) {
                val res = pm.getResourcesForApplication(appInfo)
                @Suppress("DEPRECATION")
                res.getDrawableForDensity(iconRes, targetDensity, null) ?: pm.getApplicationIcon(appInfo)
            } else {
                pm.getApplicationIcon(appInfo)
            }
        }.getOrElse {
            // Apps ocultas/raras (catálogo Jancar) que no resuelven recursos: icono genérico.
            runCatching { pm.getApplicationIcon(packageName) }.getOrNull()
        }
    }
}
